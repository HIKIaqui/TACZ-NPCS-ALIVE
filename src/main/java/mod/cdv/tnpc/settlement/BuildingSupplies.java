package mod.cdv.tnpc.settlement;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.inventory.InventoryExchange;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.EventHooks;

final class BuildingSupplies {
    private static final int WOOD_RADIUS = 16;
    private static final int SOIL_RADIUS = 12;
    private static final int MAX_BASE_GAP = 6;
    private static final int MAX_TREE_RADIUS = 8;
    private static final int MAX_TREE_HEIGHT = 40;
    private static final int MAX_TREE_LOGS = 256;
    private static final Map<Item, List<Item>> LOG_INPUTS = new HashMap<>();
    private static RecipeManager recipes;

    private record BlockHarvest(BlockPos pos, BlockState state, List<ItemStack> drops) {}

    private BuildingSupplies() {}

    static void clearCache() {
        recipes = null;
        LOG_INPUTS.clear();
    }

    static List<Item> logInputs(ServerLevel level, Item needed) {
        if (recipes != level.getRecipeManager()) {
            LOG_INPUTS.clear();
            recipes = level.getRecipeManager();
        }
        return LOG_INPUTS.computeIfAbsent(needed, material -> BuiltInRegistries.ITEM.getTag(ItemTags.LOGS)
            .stream().flatMap(net.minecraft.core.HolderSet.Named::stream).map(net.minecraft.core.Holder::value)
            .filter(log -> recipeResult(level, log).is(material)).toList());
    }

    private static ItemStack recipeResult(ServerLevel level, Item item) {
        var input = CraftingInput.of(1, 1, List.of(new ItemStack(item)));
        return level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
            .map(recipe -> recipe.value().assemble(input, level.registryAccess())).orElse(ItemStack.EMPTY);
    }

    static boolean craft(AutoGunOperator npc, ServerLevel level, Item inputItem, Item needed) {
        var inventory = npc.getNpcInventory();
        var cargo = new ArrayList<>(inventory.cargoSnapshot());
        var present = cargo.stream().filter(stack -> stack.is(inputItem)).findFirst();
        if (present.isEmpty()) return false;
        var input = CraftingInput.of(1, 1, List.of(present.get().copyWithCount(1)));
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level);
        if (recipe.isEmpty()) return false;
        var result = recipe.get().value().assemble(input, level.registryAccess());
        if (!result.is(needed)) return false;
        present.get().shrink(1);
        cargo.removeIf(ItemStack::isEmpty);
        InventoryExchange.insert(cargo, result);
        recipe.get().value().getRemainingItems(input).forEach(stack -> InventoryExchange.insert(cargo, stack));
        if (!inventory.canReplaceCargo(cargo)) return false;
        inventory.replaceCargo(cargo);
        npc.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    static boolean mayPickUp(AutoGunOperator npc, ItemEntity entity, Item needed, List<Item> inputs) {
        return entity.isAlive() && !entity.hasPickUpDelay()
            && (entity.getTarget() == null || entity.getTarget().equals(npc.getUUID()))
            && (entity.getItem().is(needed) || inputs.contains(entity.getItem().getItem()));
    }

    static boolean pickUp(AutoGunOperator npc, ItemEntity entity, Item needed, List<Item> inputs) {
        if (!mayPickUp(npc, entity, needed, inputs)) return false;
        var stack = entity.getItem();
        int moved = npc.getNpcInventory().insert(stack);
        if (moved == 0) return false;
        npc.take(entity, moved);
        stack.shrink(moved);
        if (stack.isEmpty()) entity.discard();
        else entity.setItem(stack);
        return true;
    }

    static List<BlockPos> soilSources(ServerLevel level, AutoGunOperator npc, SettlementLedger ledger, int minY) {
        var center = npc.blockPosition();
        var exposed = new ArrayList<BlockPos>();
        var flat = new ArrayList<BlockPos>();
        for (int x = center.getX() - SOIL_RADIUS; x <= center.getX() + SOIL_RADIUS; x++) {
            for (int z = center.getZ() - SOIL_RADIUS; z <= center.getZ() + SOIL_RADIUS; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                var pos = new BlockPos(x, y, z);
                if (Math.abs(y - center.getY()) > 4 || !mayDigSoil(level, ledger, pos, minY)) continue;
                boolean besideAir = Direction.Plane.HORIZONTAL.stream().map(pos::relative)
                    .anyMatch(side -> level.hasChunkAt(side) && level.getBlockState(side).isAir());
                (besideAir ? exposed : flat).add(pos);
            }
        }
        Comparator<BlockPos> nearest = Comparator.comparingDouble(pos -> pos.distSqr(center));
        exposed.sort(nearest);
        flat.sort(nearest);
        var candidates = new ArrayList<>(exposed.subList(0, Math.min(exposed.size(), 8)));
        candidates.addAll(flat.subList(0, Math.min(flat.size(), 12 - candidates.size())));
        return candidates;
    }

    private static boolean mayDigSoil(ServerLevel level, SettlementLedger ledger, BlockPos pos, int minY) {
        if (pos.getY() < minY || level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())
            || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        var state = level.getBlockState(pos);
        return isTopsoil(state)
            && level.getBlockState(pos.above()).isAir()
            && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
            && !ledger.overlaps(new AABB(pos).inflate(2, 1, 2), null);
    }

    static boolean digSoil(AutoGunOperator npc, ServerLevel level, SettlementLedger ledger, BlockPos pos, int minY) {
        if (!EventHooks.canEntityGrief(level, npc) || !mayDigSoil(level, ledger, pos, minY)) return false;
        var soil = blockHarvest(npc, level, pos, ItemStack.EMPTY);
        return soil.drops().stream().anyMatch(stack -> stack.is(Items.DIRT)) && harvest(npc, level, List.of(soil));
    }

    static boolean isTopsoil(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK);
    }

    static boolean collectExcavatedSoil(AutoGunOperator npc, ServerLevel level, BlockPos pos) {
        var soil = blockHarvest(npc, level, pos, ItemStack.EMPTY);
        if (!level.getBlockState(pos).equals(soil.state()) || !level.destroyBlock(pos, false, npc)) return false;
        for (var drop : soil.drops()) {
            int collected = npc.getNpcInventory().insert(drop);
            if (collected < drop.getCount()) Block.popResource(level, pos, drop.copyWithCount(drop.getCount() - collected));
        }
        npc.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    static List<BlockPos> trees(ServerLevel level, AutoGunOperator npc, SettlementLedger ledger, List<Item> materials) {
        BlockPos center = npc.blockPosition();
        var logs = new ArrayList<BlockPos>();
        for (int x = center.getX() - WOOD_RADIUS; x <= center.getX() + WOOD_RADIUS; x++) {
            for (int z = center.getZ() - WOOD_RADIUS; z <= center.getZ() + WOOD_RADIUS; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                for (int y = center.getY() - 2; y <= center.getY() + MAX_BASE_GAP; y++) {
                    var pos = new BlockPos(x, y, z);
                    var state = level.getBlockState(pos);
                    if (state.is(BlockTags.LOGS) && materials.contains(state.getBlock().asItem())) {
                        logs.add(pos);
                        break;
                    }
                }
            }
        }
        logs.sort(Comparator.comparingDouble(pos -> pos.distSqr(center)));
        var trees = new ArrayList<BlockPos>();
        var confirmed = new HashSet<BlockPos>();
        for (BlockPos pos : logs) {
            if (!confirmed.contains(pos)) {
                var trunk = treeLogs(level, ledger, pos);
                if (trunk.isEmpty()) continue;
                confirmed.addAll(trunk);
            }
            trees.add(pos);
            if (trees.size() == 12) break;
        }
        return trees;
    }

    private static List<BlockPos> treeLogs(ServerLevel level, SettlementLedger ledger, BlockPos anchor) {
        if (!level.hasChunkAt(anchor) || !level.getWorldBorder().isWithinBounds(anchor)) return List.of();
        var first = level.getBlockState(anchor);
        if (!first.is(BlockTags.LOGS) || !hasTreeSoil(level, anchor, first.getBlock())) return List.of();
        var visited = new HashSet<BlockPos>();
        var pending = new ArrayDeque<BlockPos>();
        var trunk = new ArrayList<BlockPos>();
        visited.add(anchor);
        pending.add(anchor);
        while (!pending.isEmpty()) {
            var pos = pending.removeFirst();
            if (ledger.overlaps(new AABB(pos), null)) return List.of();
            trunk.add(pos);
            // Generated trunks and branches can step diagonally between layers.
            for (var neighbor : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
                if (level.isOutsideBuildHeight(neighbor)) continue;
                var candidate = neighbor.immutable();
                if (!visited.add(candidate)) continue;
                if (!level.hasChunkAt(candidate)) return List.of();
                if (!level.getBlockState(candidate).is(first.getBlock())) continue;
                if (!level.getWorldBorder().isWithinBounds(candidate)
                    || Math.abs(candidate.getX() - anchor.getX()) > MAX_TREE_RADIUS
                    || Math.abs(candidate.getZ() - anchor.getZ()) > MAX_TREE_RADIUS
                    || Math.abs(candidate.getY() - anchor.getY()) > MAX_TREE_HEIGHT
                    || trunk.size() + pending.size() >= MAX_TREE_LOGS) return List.of();
                pending.add(candidate);
            }
        }
        trunk.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed());
        return hasCanopy(level, trunk.getFirst()) ? trunk : List.of();
    }

    private static boolean hasTreeSoil(ServerLevel level, BlockPos anchor, Block log) {
        int gap = 0;
        for (var pos = anchor.below(); !level.isOutsideBuildHeight(pos); pos = pos.below()) {
            var state = level.getBlockState(pos);
            if (state.is(log)) continue;
            if (state.isAir() && gap++ < MAX_BASE_GAP) continue;
            return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.NYLIUM);
        }
        return false;
    }

    private static boolean hasCanopy(ServerLevel level, BlockPos tip) {
        for (BlockPos crown : BlockPos.betweenClosed(tip.offset(-2, -1, -2), tip.offset(2, 2, 2))) {
            if (!level.hasChunkAt(crown)) continue;
            var state = level.getBlockState(crown);
            if (state.is(BlockTags.LEAVES) && (!state.hasProperty(LeavesBlock.PERSISTENT) || !state.getValue(LeavesBlock.PERSISTENT)))
                return true;
        }
        return false;
    }

    static boolean harvest(AutoGunOperator npc, ServerLevel level, SettlementLedger ledger, BlockPos pos, List<Item> materials) {
        if (!EventHooks.canEntityGrief(level, npc)) return false;
        var trunk = treeLogs(level, ledger, pos);
        if (trunk.isEmpty() || !materials.contains(level.getBlockState(pos).getBlock().asItem())) return false;
        var tool = npc.getMainHandItem();
        return harvest(npc, level, trunk.stream().map(log -> blockHarvest(npc, level, log, tool)).toList());
    }

    private static BlockHarvest blockHarvest(AutoGunOperator npc, ServerLevel level, BlockPos pos, ItemStack tool) {
        var state = level.getBlockState(pos);
        return new BlockHarvest(pos, state, Block.getDrops(state, level, pos, level.getBlockEntity(pos), npc, tool));
    }

    private static boolean harvest(AutoGunOperator npc, ServerLevel level, List<BlockHarvest> blocks) {
        var inventory = npc.getNpcInventory();
        var plannedCargo = new ArrayList<>(inventory.cargoSnapshot());
        for (var block : blocks) {
            block.drops().forEach(drop -> InventoryExchange.insert(plannedCargo, drop));
            if (!inventory.canReplaceCargo(plannedCargo)) return false;
        }

        // Trees arrive in top-down order, so a failed break keeps the base intact.
        var cargo = new ArrayList<>(inventory.cargoSnapshot());
        boolean cut = false;
        for (var block : blocks) {
            if (!level.getBlockState(block.pos()).equals(block.state()) || !level.destroyBlock(block.pos(), false, npc)) break;
            block.drops().forEach(drop -> InventoryExchange.insert(cargo, drop));
            cut = true;
        }
        if (!cut) return false;
        inventory.replaceCargo(cargo);
        npc.swing(InteractionHand.MAIN_HAND);
        return true;
    }
}
