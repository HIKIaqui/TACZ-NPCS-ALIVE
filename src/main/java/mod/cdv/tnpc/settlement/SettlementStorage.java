package mod.cdv.tnpc.settlement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import mod.cdv.tnpc.companion.HomeChestAnimation;
import mod.cdv.tnpc.companion.HomeSupplies;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.inventory.NpcInventoryConfig;
import mod.cdv.tnpc.settlement.SettlementLedger.Site;
import mod.cdv.tnpc.settlement.SettlementLedger.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

/** Physical storage belongs to a completed blueprint. Never search arbitrary nearby containers. */
final class SettlementStorage {
    private SettlementStorage() {}

    static List<BlockPos> positions(Village village) {
        Site store = village.support.get(NpcSchematics.STORAGE);
        if (store == null || store.completed == null) return List.of();
        return store.completed.chests().stream().map(store.origin::offset).toList();
    }

    @Nullable static Container chest(ServerLevel level, Village village, BlockPos pos) {
        Site store = village.support.get(NpcSchematics.STORAGE);
        if (store == null || store.completed == null || !level.hasChunkAt(pos)
            || !store.completed.chests().contains(pos.subtract(store.origin))) return null;
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CHEST)) return null;
        // A player can connect a second chest from outside the storage plan.
        if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            var other = pos.relative(ChestBlock.getConnectedDirection(state));
            if (!store.completed.chests().contains(other.subtract(store.origin))) return null;
        }
        return HomeSupplies.chest(level, pos);
    }

    static long day(ServerLevel level) {
        return Math.floorDiv(level.getServer().overworld().getDayTime(), 24_000L);
    }

    static void tick(ServerLevel level, SettlementLedger ledger, long today) {
        for (Village village : ledger.villages()) {
            if (village.support.isEmpty()) continue;
            for (var entry : village.support.entrySet()) {
                Site farm = entry.getValue();
                if (entry.getKey().equals(NpcSchematics.STORAGE) || farm.completed == null) continue;
                if (today > farm.productionDay) {
                    // The first harvest is the first dawn AFTER completion. Clock rewinds never replay it.
                    if (farm.productionDay != Long.MIN_VALUE && village.population() > 0) {
                        long days = today - farm.productionDay;
                        NpcSchematics.production(farm.completed, entry.getKey()).forEach((id, count) ->
                            farm.pending.merge(id, days * count, Long::sum));
                    }
                    farm.productionDay = today;
                    ledger.setDirty();
                }
                if (!farm.pending.isEmpty() && deliver(level, village, farm)) ledger.setDirty();
            }
        }
    }

    private static boolean deliver(ServerLevel level, Village village, Site farm) {
        boolean changed = false;
        // Never load a chunk to deliver. The remaining counts are part of the save, including partial deliveries.
        for (BlockPos pos : positions(village)) {
            if (farm.pending.isEmpty()) break;
            var container = chest(level, village, pos);
            if (container == null) continue;
            var iterator = farm.pending.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                var item = BuiltInRegistries.ITEM.get(entry.getKey());
                if (item == Items.AIR) continue;
                int requested = (int) Math.min(entry.getValue(), (long) container.getContainerSize() * container.getMaxStackSize());
                int moved = HomeSupplies.store(container, new ItemStack(item, requested));
                if (moved == 0) continue;
                changed = true;
                if (entry.getValue() == moved) iterator.remove();
                else entry.setValue(entry.getValue() - moved);
            }
        }
        return changed;
    }

    static boolean needsFood(AutoGunOperator npc) {
        var settings = NpcBehaviorConfig.restFor(npc.getTemplateId());
        return settings.enabled() && settings.maintenance().eatFood() && npc.getHealth() < npc.getMaxHealth()
            && npc.getNpcInventory().findFoodForRest().isEmpty();
    }

    static boolean full(AutoGunOperator npc) {
        return npc.getNpcInventory().cargoSnapshot().size() >= NpcInventoryConfig.forLoadout(npc.getTemplateId()).maxCargoSlots();
    }

    static boolean meal(AutoGunOperator npc, ItemStack stack) {
        return stack.getUseAnimation() == UseAnim.EAT && stack.getFoodProperties(npc) != null;
    }

    static boolean has(Container chest, Predicate<ItemStack> matches) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            var stack = chest.getItem(slot);
            if (!stack.isEmpty() && matches.test(stack)) return true;
        }
        return false;
    }

    static boolean take(ServerLevel level, Village village, BlockPos pos, AutoGunOperator npc,
                        Predicate<ItemStack> matches, int amount) {
        var chest = chest(level, village, pos);
        if (chest == null || amount <= 0) return false;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack current = chest.getItem(slot);
            if (current.isEmpty() || !matches.test(current)) continue;
            int count = npc.getNpcInventory().insert(current.copyWithCount(Math.min(amount, current.getCount())));
            if (count == 0) continue;
            chest.removeItem(slot, count);
            chest.setChanged();
            HomeChestAnimation.open(level, pos, chest);
            return true;
        }
        return false;
    }

    static int demand(Site site, Item material) {
        int count = 0;
        for (int i = site.finished.nextClearBit(0); i < site.work.size(); i = site.finished.nextClearBit(i + 1)) {
            if (site.work.get(i).item() == material) count++;
        }
        return count;
    }

    /** Only ordinary building resources and produce, never escort deliveries, equipment, or customized stacks. */
    static List<ItemStack> surplus(ServerLevel level, Village village, AutoGunOperator npc, @Nullable Site project) {
        var types = new HashSet<Item>();
        var reserved = new HashSet<Item>();
        types.add(Items.DIRT);
        var buildings = new ArrayList<>(village.support.values());
        buildings.addAll(village.homes);
        for (Site building : buildings) {
            if (building.completed != null) {
                for (var piece : building.completed.pieces()) if (!piece.removing()) types.add(piece.item());
            }
            if (building == project && building.project != null) {
                for (int i = building.finished.nextClearBit(0); i < building.work.size(); i = building.finished.nextClearBit(i + 1)) {
                    var piece = building.work.get(i);
                    if (!piece.removing()) reserved.add(piece.item());
                }
            }
        }
        for (var type : List.copyOf(types)) types.addAll(BuildingSupplies.logInputs(level, type));
        for (var type : List.copyOf(reserved)) reserved.addAll(BuildingSupplies.logInputs(level, type));
        village.support.forEach((type, building) -> {
            if (building.completed != null) NpcSchematics.production(building.completed, type).keySet()
                .forEach(id -> types.add(BuiltInRegistries.ITEM.get(id)));
        });
        var policy = NpcInventoryConfig.forLoadout(npc.getTemplateId());
        for (var currency : NpcInventoryConfig.currencies())
            types.remove(BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(currency.item())));
        types.removeAll(reserved);
        var result = new ArrayList<ItemStack>();
        boolean keepMeal = true;
        for (var stack : npc.getNpcInventory().cargoSnapshot()) {
            if (!types.contains(stack.getItem()) || policy.protectedItem(stack) || !stack.isStackable()
                || !ItemStack.isSameItemSameComponents(stack, new ItemStack(stack.getItem()))) continue;
            if (keepMeal && meal(npc, stack)) {
                stack.shrink(1);
                keepMeal = false;
            }
            if (!stack.isEmpty()) result.add(stack);
        }
        return result;
    }

    static boolean deposit(ServerLevel level, Village village, BlockPos pos, AutoGunOperator npc, @Nullable Site project) {
        var chest = chest(level, village, pos);
        if (chest == null) return false;
        var cargo = npc.getNpcInventory().cargoSnapshot();
        boolean changed = false;
        for (var extra : surplus(level, village, npc, project)) {
            int moved = HomeSupplies.store(chest, extra);
            if (moved == 0) continue;
            changed = true;
            for (var stack : cargo) {
                if (!ItemStack.isSameItemSameComponents(stack, extra)) continue;
                int count = Math.min(stack.getCount(), moved);
                stack.shrink(count);
                moved -= count;
                if (moved == 0) break;
            }
        }
        if (changed) {
            npc.getNpcInventory().replaceCargo(cargo);
            HomeChestAnimation.open(level, pos, chest);
        }
        return changed;
    }
}
