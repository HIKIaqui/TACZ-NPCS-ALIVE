package mod.cdv.tnpc.settlement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Immutable, resolved data for a single stage. A saved project can outlive the data pack that started it. */
record BuildingPlan(ResourceLocation id, Vec3i size, int capacity, List<Piece> pieces,
                    Map<BlockPos, BlockState> blocks, List<BlockPos> beds, List<BlockPos> chests, AABB localBounds) {
    static final int PLOT_SIZE = 15;
    record Cell(BlockPos pos, BlockState state) {}
    private static final ResourceLocation NO_MATERIAL = ResourceLocation.withDefaultNamespace("air");

    record Piece(List<Cell> cells, ResourceLocation material, boolean excavating) {
        Piece(List<Cell> cells, ResourceLocation material) {
            this(cells, material, false);
        }

        boolean removing() { return NO_MATERIAL.equals(material); }

        Item item() { return BuiltInRegistries.ITEM.get(material); }
    }

    private static final Comparator<BlockPos> ORDER = Comparator.<BlockPos>comparingInt(BlockPos::getY)
        .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX);

    static BuildingPlan fromTemplate(StructureTemplate template, NpcSchematics.Definition definition) {
        Vec3i size = template.getSize();
        if (size.getX() < 1 || size.getZ() < 1 || size.getY() < 1 || size.getX() > PLOT_SIZE || size.getZ() > PLOT_SIZE)
            throw new IllegalArgumentException("Expected a non-empty template with a footprint of at most 15 x 15");
        var raw = template.save(new CompoundTag());
        var palette = raw.contains("palettes", Tag.TAG_LIST)
            ? raw.getList("palettes", Tag.TAG_LIST).getList(0) : raw.getList("palette", Tag.TAG_COMPOUND);
        var states = new ArrayList<BlockState>();
        for (int i = 0; i < palette.size(); i++) states.add(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), palette.getCompound(i)));

        var blocks = new LinkedHashMap<BlockPos, BlockState>();
        var entries = raw.getList("blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            var tag = entries.getCompound(i);
            var pos = tag.getList("pos", Tag.TAG_INT);
            var state = states.get(tag.getInt("state"));
            if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) continue;
            var rel = new BlockPos(pos.getInt(0), pos.getInt(1), pos.getInt(2));
            if (rel.getX() < 0 || rel.getY() < 0 || rel.getZ() < 0 || rel.getX() >= size.getX()
                || rel.getY() >= size.getY() || rel.getZ() >= size.getZ())
                throw new IllegalArgumentException("Block outside template bounds at " + rel.toShortString());
            blocks.put(rel, state);
        }
        if (blocks.isEmpty()) throw new IllegalArgumentException("Template is empty");
        if (!blocks.keySet().containsAll(definition.positionOverrides().keySet()))
            throw new IllegalArgumentException("A position override points to an empty cell or outside the template");

        var cells = blocks.keySet().stream().sorted(ORDER).toList();
        var handled = new HashSet<BlockPos>();
        var pieces = new ArrayList<Piece>();
        for (BlockPos pos : cells) {
            if (!handled.add(pos)) continue;
            BlockState state = blocks.get(pos);
            var pair = new ArrayList<Cell>();
            pair.add(new Cell(pos, state));
            var other = partner(pos, state);
            if (other != null) {
                BlockState partnerState = blocks.get(other);
                if (partnerState == null || !partnerState.is(state.getBlock()) || !pos.equals(partner(other, partnerState)))
                    throw new IllegalArgumentException("Missing other half of block at " + pos.toShortString());
                handled.add(other);
                if (state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD)
                    pair.addFirst(new Cell(other, partnerState));
                else pair.add(new Cell(other, partnerState));
            }
            Cell first = pair.getFirst();
            Item material = definition.materialOverrides().getOrDefault(BuiltInRegistries.BLOCK.getKey(first.state().getBlock()), definition.material());
            for (Cell cell : pair) {
                Item override = definition.positionOverrides().get(cell.pos());
                if (override != null) { material = override; break; }
            }
            pieces.add(new Piece(List.copyOf(pair), BuiltInRegistries.ITEM.getKey(material)));
        }
        // Finish the basic shelter before beds and other floor furniture.
        pieces.sort(Comparator.comparingInt(piece -> piece.cells().getFirst().state().getBlock() instanceof BedBlock ? 1 : 0));
        return create(definition.id(), template.getSize(), definition.capacity(), pieces);
    }

    @Nullable private static BlockPos partner(BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BedBlock) {
            var facing = state.getValue(BedBlock.FACING);
            return pos.relative(state.getValue(BedBlock.PART) == BedPart.FOOT ? facing : facing.getOpposite());
        }
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF))
            return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
        return null;
    }

    private static BuildingPlan create(ResourceLocation id, Vec3i size, int capacity, List<Piece> pieces) {
        var blocks = new LinkedHashMap<BlockPos, BlockState>();
        var beds = new ArrayList<BlockPos>();
        var chests = new ArrayList<BlockPos>();
        var bounds = new AABB(Vec3.ZERO, Vec3.atLowerCornerOf(size));
        for (Piece piece : pieces) {
            if (piece.excavating()) continue;
            for (Cell cell : piece.cells()) {
                blocks.put(cell.pos(), cell.state());
                if (cell.state().is(Blocks.CHEST)) chests.add(cell.pos());
                if (cell.pos().getY() < 0) bounds = bounds.minmax(new AABB(cell.pos()));
                if (cell.state().getBlock() instanceof BedBlock && cell.state().getValue(BedBlock.PART) == BedPart.HEAD)
                    beds.add(cell.pos());
            }
        }
        if (capacity > beds.size()) throw new IllegalArgumentException("Capacity " + capacity + " exceeds " + beds.size() + " beds");
        return new BuildingPlan(id, size, capacity, List.copyOf(pieces), Map.copyOf(blocks), List.copyOf(beds), List.copyOf(chests), bounds);
    }

    AABB bounds(BlockPos origin) {
        return localBounds.move(origin);
    }

    BuildingPlan withGroundwork(@Nullable BuildingPlan previous, List<BlockPos> supports, List<BlockPos> cuts) {
        var work = new ArrayList<Piece>();
        for (BlockPos pos : cuts) {
            work.add(new Piece(List.of(new Cell(pos, Blocks.AIR.defaultBlockState())), NO_MATERIAL, true));
        }
        // Later expansions keep foundations built and paid for by earlier phases.
        if (previous != null) {
            for (Piece piece : previous.pieces()) {
                if (piece.cells().getFirst().pos().getY() < 0) work.add(piece);
            }
        }
        for (BlockPos pos : supports) {
            work.add(new Piece(List.of(new Cell(pos, Blocks.DIRT.defaultBlockState())), BuiltInRegistries.ITEM.getKey(Items.DIRT)));
        }
        if (work.isEmpty()) return this;
        work.addAll(pieces);
        return create(id, size, capacity, work);
    }

    List<Piece> workFrom(@Nullable BuildingPlan previous) {
        if (previous == null) return pieces;
        var work = new ArrayList<Piece>();
        // Remove only cells from the previous layout that the new template leaves empty.
        for (Piece piece : previous.pieces().reversed()) {
            if (piece.excavating()) continue;
            var removals = piece.cells().stream().filter(cell -> !blocks.containsKey(cell.pos()))
                .map(cell -> new Cell(cell.pos(), Blocks.AIR.defaultBlockState())).toList();
            if (!removals.isEmpty()) work.add(new Piece(removals, NO_MATERIAL));
        }
        work.addAll(pieces);
        return List.copyOf(work);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("id", id.toString());
        tag.putIntArray("size", new int[] {size.getX(), size.getY(), size.getZ()});
        tag.putInt("capacity", capacity);
        var entries = new ListTag();
        for (Piece piece : pieces) {
            var entry = new CompoundTag();
            entry.putString("material", piece.material().toString());
            if (piece.excavating()) entry.putBoolean("excavating", true);
            var cells = new ListTag();
            for (Cell cell : piece.cells()) {
                var part = NbtUtils.writeBlockState(cell.state());
                part.putLong("position", cell.pos().asLong());
                cells.add(part);
            }
            entry.put("cells", cells);
            entries.add(entry);
        }
        tag.put("pieces", entries);
        return tag;
    }

    static BuildingPlan load(CompoundTag tag) {
        var size = tag.getIntArray("size");
        var pieces = new ArrayList<Piece>();
        var entries = tag.getList("pieces", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            ResourceLocation material = ResourceLocation.parse(entry.getString("material"));
            boolean excavating = entry.getBoolean("excavating");
            var parts = entry.getList("cells", Tag.TAG_COMPOUND);
            var cells = new ArrayList<Cell>();
            for (int j = 0; j < parts.size(); j++) {
                var p = parts.getCompound(j);
                if (!BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(p.getString("Name"))))
                    throw new IllegalArgumentException("Unknown saved block " + p.getString("Name"));
                cells.add(new Cell(BlockPos.of(p.getLong("position")), NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), p)));
            }
            if (cells.isEmpty() || excavating != material.equals(NO_MATERIAL))
                throw new IllegalArgumentException("Invalid saved material or cell data");
            if (excavating && (cells.size() != 1 || !cells.getFirst().state().isAir() || cells.getFirst().pos().getY() != 0))
                throw new IllegalArgumentException("Invalid saved excavation");
            pieces.add(new Piece(List.copyOf(cells), material, excavating));
        }
        return create(ResourceLocation.parse(tag.getString("id")), new Vec3i(size[0], size[1], size[2]), tag.getInt("capacity"), pieces);
    }
}
