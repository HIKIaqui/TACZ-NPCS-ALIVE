package mod.cdv.tnpc.settlement;

import java.util.ArrayList;
import java.util.List;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

final class ConstructionSite {
    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    record Upgrade(@Nullable BuildingPlan plan, @Nullable String blocker) {}
    record Plot(BlockPos origin, BuildingPlan plan) {}
    private record Groundwork(List<BlockPos> supports, List<BlockPos> cuts) {}

    private ConstructionSite() {}

    @Nullable
    static BlockPos find(AutoGunOperator npc, ServerLevel level, SettlementLedger ledger, BuildingPlan plan,
                         List<NpcSchematics.Model> expansions) {
        BlockPos center = npc.blockPosition();
        BlockPos fallback = null;
        for (int radius : new int[] {5, 9, 13, 17, 20, 24}) {
            int first = npc.getRandom().nextInt(4);
            for (int i = 0; i < 4; i++) {
                Direction side = Direction.from2DDataValue((first + i) % 4);
                BlockPos location = center.relative(side, radius);
                if (!level.hasChunkAt(location)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, location.getX(), location.getZ());
                if (Math.abs(y - center.getY()) > 3) continue;
                var origin = new BlockPos(location.getX() - plan.size().getX() / 2, y, location.getZ() - plan.size().getZ() / 2);
                if (!ledger.plotAvailable(origin, plan, null) || !fits(level, origin, plan, null)) continue;
                if (expansions.isEmpty()) return origin;
                for (var expansion : expansions) {
                    var future = prepareUpgrade(level, origin, expansion, plan).plan();
                    if (future != null && !ledger.overlaps(future.bounds(origin).inflate(1), null)) return origin;
                }
                if (fallback == null) fallback = origin;
            }
        }
        return fallback;
    }

    @Nullable
    static Plot findPlot(AutoGunOperator npc, ServerLevel level, SettlementLedger ledger,
                         SettlementLedger.Site home, BuildingPlan plan) {
        var center = home.center();
        // Survey only loaded terrain. Prefer nearby level sites, then the least earthwork.
        Plot best = null;
        int bestCost = Integer.MAX_VALUE;
        int first = npc.getRandom().nextInt(4);
        for (int radius : new int[] { 20, 22, 24 }) {
            for (int offset : new int[] { 0, -6, 6, -12, 12, 18, radius }) {
                for (int i = 0; i < 4; i++) {
                    Direction dir = Direction.from2DDataValue((first + i) % 4);
                    BlockPos pos = center.relative(dir, radius).relative(dir.getClockWise(), offset);
                    if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ());
                    if (Math.abs(y - center.getY()) > 4) continue;
                    var corner = new BlockPos(pos.getX() - plan.size().getX() / 2, y, pos.getZ() - plan.size().getZ() / 2);
                    if (!ledger.plotAvailable(corner, plan, null)) continue;
                    for (int dy : new int[] { 0, -1, 1 }) {
                        var start = corner.offset(0, dy, 0);
                        var terrain = new Groundwork(new ArrayList<>(), new ArrayList<>());
                        if (obstruction(level, start, plan, null, terrain) != null) continue;
                        int cost = terrain.cuts().size() + terrain.supports().size();
                        if (cost >= bestCost) continue;
                        best = new Plot(start, plan.withGroundwork(null, terrain.supports(), terrain.cuts()));
                        if (cost == 0) return best;
                        bestCost = cost;
                    }
                }
            }
        }
        return best;
    }

    static boolean fits(ServerLevel level, BlockPos origin, BuildingPlan plan, @Nullable BuildingPlan previous) {
        return obstruction(level, origin, plan, previous, null) == null;
    }

    static Upgrade prepareUpgrade(ServerLevel level, BlockPos origin, NpcSchematics.Model model, BuildingPlan previous) {
        var groundwork = new Groundwork(new ArrayList<>(), new ArrayList<>());
        var blocker = obstruction(level, origin, model.plan(), previous, groundwork);
        if (blocker != null) return new Upgrade(null, blocker);
        return new Upgrade(model.plan().withGroundwork(previous, groundwork.supports(), groundwork.cuts()), null);
    }

    @Nullable
    private static String obstruction(ServerLevel level, BlockPos origin, BuildingPlan plan, @Nullable BuildingPlan previous,
                                      @Nullable Groundwork groundwork) {
        var last = origin.offset(plan.size().getX() - 1, plan.size().getY() - 1, plan.size().getZ() - 1);
        if (level.isOutsideBuildHeight(origin.below()) || level.isOutsideBuildHeight(last))
            return "outside the build height";
        if (!level.getWorldBorder().isWithinBounds(origin) || !level.getWorldBorder().isWithinBounds(last))
            return "outside the world border";
        for (int x = origin.getX() >> 4; x <= last.getX() >> 4; x++) {
            for (int z = origin.getZ() >> 4; z <= last.getZ() >> 4; z++) {
                if (!level.hasChunk(x, z)) return "waiting for chunk " + x + ", " + z;
            }
        }
        var oldBounds = previous == null ? null : previous.bounds(origin);
        for (BlockPos foot : BlockPos.betweenClosed(origin, new BlockPos(last.getX(), origin.getY(), last.getZ()))) {
            var support = foot.below();
            if (!level.getFluidState(foot).isEmpty()) return "fluid at " + foot.toShortString();
            if (sturdyGround(level, support)) continue;
            var relative = support.subtract(origin);
            boolean existingFoundation = previous != null && previous.blocks().containsKey(relative);
            boolean underNewArea = oldBounds == null || !oldBounds.contains(Vec3.atCenterOf(foot));
            // An annex can fill a shallow dry dip with collected soil.
            if (groundwork == null || (!underNewArea && !existingFoundation) || level.isOutsideBuildHeight(support.below())
                || !soft(level, support, level.getBlockState(support)) || !sturdyGround(level, support.below()))
                return "needs solid ground at " + support.toShortString();
            if (!existingFoundation) groundwork.supports().add(relative);
        }
        for (BlockPos pos : BlockPos.betweenClosed(origin, last)) {
            BlockPos relative = pos.subtract(origin);
            BlockState state = level.getBlockState(pos);
            BlockState desired = plan.blocks().get(relative);
            BlockState before = previous == null ? null : previous.blocks().get(relative);
            if (desired != null && previous != null && same(state, desired)) continue;
            boolean insideExisting = oldBounds != null && oldBounds.contains(Vec3.atCenterOf(pos));
            // Decorations in the original room can stay when neither blueprint uses that position.
            if (before == null && desired == null && insideExisting) continue;
            if (groundwork != null && relative.getY() == 0 && !insideExisting && canExcavate(level, pos, state)) {
                groundwork.cuts().add(relative.immutable());
                continue;
            }
            if (!soft(level, pos, state) && (before == null || !same(state, before)))
                return "blocked by " + state.getBlock().builtInRegistryHolder().key().location() + " at " + pos.toShortString();
            if (before != null && level.getBlockEntity(pos) != null)
                return "existing block entity at " + pos.toShortString();
        }
        return null;
    }

    private static boolean sturdyGround(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP);
    }

    static boolean same(BlockState actual, BlockState wanted) {
        if (actual.equals(wanted)) return true;
        // Sleeping and door interaction may update properties while an adjacent phase is under construction.
        if (!actual.is(wanted.getBlock())) return false;
        // Growth, soil hydration and leaf distance change as the plot matures.
        if (actual.is(Blocks.FARMLAND) || actual.getBlock() instanceof net.minecraft.world.level.block.CropBlock)
            return true;
        if (actual.hasProperty(BlockStateProperties.DISTANCE))
            actual = actual.setValue(BlockStateProperties.DISTANCE, wanted.getValue(BlockStateProperties.DISTANCE));
        if (actual.hasProperty(BlockStateProperties.OCCUPIED))
            actual = actual.setValue(BlockStateProperties.OCCUPIED, wanted.getValue(BlockStateProperties.OCCUPIED));
        if (actual.hasProperty(BlockStateProperties.OPEN))
            actual = actual.setValue(BlockStateProperties.OPEN, wanted.getValue(BlockStateProperties.OPEN));
        if (actual.hasProperty(BlockStateProperties.POWERED))
            actual = actual.setValue(BlockStateProperties.POWERED, wanted.getValue(BlockStateProperties.POWERED));
        if (actual.getBlock() instanceof FenceBlock) {
            actual = actual.setValue(FenceBlock.NORTH, wanted.getValue(FenceBlock.NORTH))
                .setValue(FenceBlock.SOUTH, wanted.getValue(FenceBlock.SOUTH))
                .setValue(FenceBlock.EAST, wanted.getValue(FenceBlock.EAST))
                .setValue(FenceBlock.WEST, wanted.getValue(FenceBlock.WEST));
        }
        return actual.equals(wanted);
    }

    static boolean matches(ServerLevel level, BlockPos origin, BuildingPlan.Piece piece) {
        for (var cell : piece.cells()) {
            BlockPos pos = origin.offset(cell.pos());
            if (!level.hasChunkAt(pos)) return false;
            var actual = level.getBlockState(pos);
            if (piece.removing() ? !soft(level, pos, actual) : !matchesCell(actual, cell)) return false;
        }
        return true;
    }

    static boolean matches(ServerLevel level, SettlementLedger.Site site, BuildingPlan.Piece piece) {
        if (matches(level, site.origin, piece)) return true;
        if (!piece.excavating() || site.project == null) return false;
        var relative = piece.cells().getFirst().pos();
        var pos = site.origin.offset(relative);
        var desired = site.project.blocks().get(relative);
        return desired != null && level.hasChunkAt(pos) && same(level.getBlockState(pos), desired);
    }

    private static boolean matchesCell(BlockState actual, BuildingPlan.Cell cell) {
        return (cell.pos().getY() < 0 && cell.state().is(Blocks.DIRT) && actual.is(Blocks.GRASS_BLOCK))
            || same(actual, cell.state());
    }

    static boolean ready(ServerLevel level, SettlementLedger.Site site, BuildingPlan.Piece piece) {
        for (var cell : piece.cells()) {
            BlockPos pos = site.origin.offset(cell.pos());
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (!level.hasChunkAt(pos.relative(side))) return false;
            }
            var actual = level.getBlockState(pos);
            if (piece.excavating()) return matches(level, site, piece) || canExcavate(level, pos, actual);
            if (matchesCell(actual, cell) || piece.removing() && soft(level, pos, actual)) continue;
            var old = site.completed == null ? null : site.completed.blocks().get(cell.pos());
            if (!soft(level, pos, actual) && (old == null || !same(actual, old) || level.getBlockEntity(pos) != null)) return false;
            if (piece.removing()) continue;
            if ((cell.pos().getY() < 0 || cell.pos().getY() == 0 && site.project != null
                && site.project.blocks().containsKey(cell.pos().below()))
                && !sturdyGround(level, pos.below())) return false;
            boolean upperHalf = cell.state().hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && cell.state().getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
            if (!upperHalf && !cell.state().canSurvive(level, pos)) return false;
            // A foot and head are both placed together, but need sturdy ground under each half.
            if (cell.state().getBlock() instanceof BedBlock
                && !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) return false;
        }
        return true;
    }

    private static boolean soft(ServerLevel level, BlockPos pos, BlockState state) {
        return level.getFluidState(pos).isEmpty() && (state.isAir()
            || state.canBeReplaced() && (state.is(BlockTags.REPLACEABLE_BY_TREES)
                || state.is(Blocks.SNOW)));
    }

    private static boolean canExcavate(ServerLevel level, BlockPos pos, BlockState actual) {
        return BuildingSupplies.isTopsoil(actual) && level.getFluidState(pos).isEmpty()
            && level.getBlockEntity(pos) == null && sturdyGround(level, pos.below())
            && soft(level, pos.above(), level.getBlockState(pos.above()));
    }

    static List<AABB> occupiedByWork(ServerLevel level, BlockPos origin, BuildingPlan.Piece piece) {
        if (piece.excavating()) return List.of(new AABB(origin.offset(piece.cells().getFirst().pos())).expandTowards(0, 1, 0));
        var occupied = new ArrayList<AABB>();
        for (var cell : piece.cells()) {
            BlockPos pos = origin.offset(cell.pos());
            if (!matchesCell(level.getBlockState(pos), cell) && !cell.state().getCollisionShape(level, pos).isEmpty())
                occupied.add(new AABB(pos));
        }
        return occupied;
    }

    static boolean apply(AutoGunOperator npc, ServerLevel level, SettlementLedger.Site site, BuildingPlan.Piece piece) {
        var item = piece.item();
        if (!ready(level, site, piece) || !EventHooks.canEntityGrief(level, npc)) return false;
        if (piece.excavating()) {
            if (matches(level, site, piece)) return true;
            var area = occupiedByWork(level, site.origin, piece).getFirst();
            if (area.intersects(npc.getBoundingBox()) || !level.getEntitiesOfClass(LivingEntity.class, area, LivingEntity::isAlive).isEmpty())
                return false;
            return BuildingSupplies.collectExcavatedSoil(npc, level, site.origin.offset(piece.cells().getFirst().pos()));
        }
        if (!piece.removing() && (item == Items.AIR || !npc.getNpcInventory().hasInCargo(item))) return false;
        var changed = new ArrayList<BuildingPlan.Cell>();
        for (var cell : piece.cells()) {
            BlockPos pos = site.origin.offset(cell.pos());
            if (matchesCell(level.getBlockState(pos), cell)) continue;
            if (!piece.removing() && !cell.state().getCollisionShape(level, pos).isEmpty()
                && !level.getEntitiesOfClass(LivingEntity.class, new AABB(pos), LivingEntity::isAlive).isEmpty()) return false;
            changed.add(cell);
        }
        if (changed.isEmpty()) return true;
        var snapshots = new ArrayList<BlockSnapshot>();
        for (var cell : changed) {
            BlockPos pos = site.origin.offset(cell.pos());
            var snapshot = BlockSnapshot.create(level.dimension(), level, pos);
            if (!level.setBlock(pos, cell.state(), PLACE_FLAGS)) {
                restore(snapshots);
                return false;
            }
            snapshots.add(snapshot);
        }
        boolean canceled = !piece.removing() && (snapshots.size() == 1
            ? EventHooks.onBlockPlace(npc, snapshots.getFirst(), Direction.UP)
            : EventHooks.onMultiBlockPlace(npc, snapshots, Direction.UP));
        if (canceled || !matches(level, site.origin, piece)
            || !piece.removing() && !npc.getNpcInventory().consumeFromCargo(item)) {
            restore(snapshots);
            return false;
        }
        for (int i = 0; i < changed.size(); i++) {
            var cell = changed.get(i);
            var before = snapshots.get(i).getState();
            var pos = site.origin.offset(cell.pos());
            level.updateNeighborsAt(pos, before.getBlock());
            before.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_ALL);
            cell.state().updateNeighbourShapes(level, pos, Block.UPDATE_ALL);
            if (piece.removing()) level.levelEvent(2001, pos, Block.getId(before));
        }
        npc.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    private static void restore(List<BlockSnapshot> snapshots) {
        for (var snapshot : snapshots.reversed()) snapshot.restore(PLACE_FLAGS);
    }
}
