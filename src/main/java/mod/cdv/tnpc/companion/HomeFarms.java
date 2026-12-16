package mod.cdv.tnpc.companion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.NpcWorkReach;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

final class HomeFarms {
    private static final int SEARCH_RADIUS = 12;
    private static final int SEARCH_HEIGHT = 3;
    private static final int STORAGE_RADIUS = 8;
    private static final int MAX_FARMLAND = (2 * SEARCH_RADIUS + 1) * (2 * SEARCH_RADIUS + 1);
    private static final String FARM = "farming";
    private static final String NOT_FOUND = "I don't know where any farm is around here. Take me to one and show me.";

    record Crop(Item seed, List<Item> outputs) {}
    record Farm(String dimension, List<BlockPos> beds) {}

    private static final Map<Block, Crop> CROPS = Map.of(
        Blocks.WHEAT, new Crop(Items.WHEAT_SEEDS, List.of(Items.WHEAT, Items.WHEAT_SEEDS)),
        Blocks.BEETROOTS, new Crop(Items.BEETROOT_SEEDS, List.of(Items.BEETROOT, Items.BEETROOT_SEEDS)),
        Blocks.CARROTS, new Crop(Items.CARROT, List.of(Items.CARROT)),
        Blocks.POTATOES, new Crop(Items.POTATO, List.of(Items.POTATO, Items.POISONOUS_POTATO))
    );

    private HomeFarms() {}

    @Nullable static Crop crop(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
            || !level.getBlockState(pos.below()).is(Blocks.FARMLAND)) return null;
        return CROPS.get(level.getBlockState(pos).getBlock());
    }

    static boolean enabled(AutoGunOperator npc) {
        return CompanionHomes.data(npc).getCompound(FARM).getBoolean("enabled");
    }

    static void stop(AutoGunOperator npc) {
        CompanionHomes.data(npc).getCompound(FARM).putBoolean("enabled", false);
    }

    @Nullable static Farm assigned(AutoGunOperator npc) {
        CompoundTag tag = CompanionHomes.data(npc).getCompound(FARM);
        long[] positions = tag.getLongArray("beds");
        if (positions.length == 0 || positions.length > MAX_FARMLAND) return null;
        var beds = new ArrayList<BlockPos>(positions.length);
        for (long pos : positions) beds.add(BlockPos.of(pos));
        return new Farm(tag.getString("dimension"), List.copyOf(beds));
    }

    @Nullable static String start(AutoGunOperator npc, ServerLevel level, boolean reassign) {
        var previous = assigned(npc);
        var farm = reassign ? null : previous;
        if (farm == null) {
            if (!level.dimension().equals(CompanionHomes.home(npc).dimension())) {
                return "Show me a farm in the same dimension as my home.";
            }
            farm = find(npc, level);
            if (farm == null) return NOT_FOUND;
        }
        boolean sameDimension = farm.dimension().equals(level.dimension().location().toString());
        if (!sameDimension || farm.beds().stream().noneMatch(level::hasChunkAt)) {
            return "Take me near the farm so I can check where to put the harvest.";
        }

        boolean sameFarm = previous == null || previous.equals(farm);
        var harvest = sameFarm ? npc.getNpcInventory().farmHarvest() : List.<ItemStack>of();
        var error = storageError(npc, level, farm, harvest);
        if (!sameFarm) npc.getNpcInventory().releaseFarmHarvest();
        var tag = new CompoundTag();
        tag.putString("dimension", farm.dimension());
        tag.putLongArray("beds", farm.beds().stream().mapToLong(BlockPos::asLong).toArray());
        tag.putBoolean("enabled", error == null);
        CompanionHomes.data(npc).put(FARM, tag);
        return error;
    }

    @Nullable private static String storageError(AutoGunOperator npc, ServerLevel level, Farm farm, List<ItemStack> harvest) {
        var outputs = new LinkedHashSet<Item>();
        for (BlockPos bed : farm.beds()) {
            var crop = crop(level, bed);
            if (crop != null) outputs.addAll(crop.outputs());
        }
        if (outputs.isEmpty()) return "I can't see any crops in that farm. Plant something or show me another farm.";
        var samples = new ArrayList<ItemStack>();
        outputs.forEach(item -> samples.add(new ItemStack(item)));
        samples.addAll(harvest);
        var reachable = new HashMap<BlockPos, Boolean>();
        var missing = new LinkedHashSet<String>();
        var marked = HomeChestOrders.target(npc, HomeChestOrders.Purpose.FARM);
        if (marked != null) {
            return HomeSupplies.chest(level, marked) != null && NpcWorkReach.route(npc, level, marked, 1) != null
                ? null : "I can't reach the farming chest. Show me another chest or switch to automatic storage.";
        }
        var chests = storage(npc, level, farm);
        for (var sample : samples) {
            boolean accepted = chests.stream().anyMatch(pos -> HomeSupplies.containsItem(HomeSupplies.chest(level, pos), sample)
                && reachable.computeIfAbsent(pos, target -> NpcWorkReach.route(npc, level, target, 1) != null));
            if (!accepted) missing.add(sample.getHoverName().getString());
        }
        if (missing.isEmpty()) return null;
        return "I don't know where to put these items: " + String.join(", ", missing)
            + ". Leave one of each in the chest you want me to use.";
    }

    @Nullable private static Farm find(AutoGunOperator npc, ServerLevel level) {
        BlockPos origin = npc.blockPosition();
        BlockPos min = origin.offset(-SEARCH_RADIUS, -SEARCH_HEIGHT, -SEARCH_RADIUS);
        BlockPos max = origin.offset(SEARCH_RADIUS, SEARCH_HEIGHT, SEARCH_RADIUS);
        var crops = new ArrayList<BlockPos>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (crop(level, pos) != null) crops.add(pos.immutable());
        }
        crops.sort(Comparator.comparingDouble(pos -> pos.distSqr(origin)));
        for (BlockPos pos : crops.stream().limit(32).toList()) {
            if (NpcWorkReach.route(npc, level, pos, 1) == null) continue;
            return new Farm(level.dimension().location().toString(), connectedBeds(level, pos, min, max));
        }
        return null;
    }

    private static List<BlockPos> connectedBeds(ServerLevel level, BlockPos start, BlockPos min, BlockPos max) {
        var found = new LinkedHashSet<BlockPos>();
        var frontier = new ArrayDeque<BlockPos>();
        found.add(start);
        frontier.add(start);
        while (!frontier.isEmpty()) {
            BlockPos current = frontier.removeFirst();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos adjacent = current.relative(side);
                if (!inSearch(level, adjacent, min, max)) continue;
                // A one-block irrigation channel is part of the same planting area.
                if (level.getBlockState(adjacent.below()).is(Blocks.WATER)
                    || level.getBlockState(adjacent).is(Blocks.WATER)) adjacent = adjacent.relative(side);
                if (inSearch(level, adjacent, min, max) && level.getBlockState(adjacent.below()).is(Blocks.FARMLAND)
                    && level.getWorldBorder().isWithinBounds(adjacent) && found.add(adjacent)) {
                    frontier.add(adjacent);
                }
            }
        }
        return found.stream().sorted().toList();
    }

    private static boolean inSearch(ServerLevel level, BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX()
            && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ() && level.hasChunkAt(pos);
    }

    static List<BlockPos> storage(AutoGunOperator npc, ServerLevel level, Farm farm) {
        var marked = HomeChestOrders.target(npc, HomeChestOrders.Purpose.FARM);
        if (marked != null) return List.of(marked);
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (var bed : farm.beds()) {
            minX = Math.min(minX, bed.getX());
            maxX = Math.max(maxX, bed.getX());
            minZ = Math.min(minZ, bed.getZ());
            maxZ = Math.max(maxZ, bed.getZ());
        }
        int radiusSquared = STORAGE_RADIUS * STORAGE_RADIUS;
        var bounds = new HomeRoom.Bounds(minX, maxX, minZ, maxZ);
        var chests = HomeSupplies.nearbyChests(level, bounds, farm.beds().getFirst().getY(), STORAGE_RADIUS);
        return chests.stream().distinct().filter(level.getWorldBorder()::isWithinBounds)
            .map(pos -> Map.entry(pos, farm.beds().stream().mapToDouble(pos::distSqr).min().orElseThrow()))
            .filter(entry -> entry.getValue() <= radiusSquared)
            .sorted(Map.Entry.<BlockPos, Double>comparingByValue().thenComparingLong(entry -> entry.getKey().asLong()))
            .map(Map.Entry::getKey).toList();
    }
}
