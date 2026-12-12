package mod.cdv.tnpc.inventory;

import java.util.*;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;

/** Bounded new cargo; existing/initial cargo is never truncated. Equipment has separate ownership. */
public final class NpcInventory {
    private final AutoGunOperator owner;
    private final List<ItemStack> cargo=new ArrayList<>();
    // Keep the current delivery separate so the house task only deposits what it harvested.
    private final List<ItemStack> farmHarvest = new ArrayList<>();
    private final List<ItemStack> expeditionLoot = new ArrayList<>();
    private final Map<UUID,Long> retry=new LinkedHashMap<>();
    public NpcInventory(AutoGunOperator owner) { this.owner=owner; }
    private NpcInventoryConfig.Profile settings() { return NpcInventoryConfig.forLoadout(owner.getTemplateId()); }
    public List<ItemStack> cargoSnapshot() { return cargo.stream().filter(s->!s.isEmpty()).map(ItemStack::copy).toList(); }
    public boolean hasCargo() {
        if (!farmHarvest.isEmpty() || !expeditionLoot.isEmpty()) return true;
        for (ItemStack stack : cargo) if (!stack.isEmpty()) return true;
        return false;
    }
    public boolean hasInCargo(Item item) {
        for (ItemStack stack : cargo) if (stack.is(item)) return true;
        return false;
    }
    public boolean consumeFromCargo(Item item) {
        for (var iterator = cargo.iterator(); iterator.hasNext(); ) {
            ItemStack stack = iterator.next();
            if (!stack.is(item)) continue;
            stack.shrink(1);
            if (stack.isEmpty()) iterator.remove();
            return true;
        }
        return false;
    }
    public List<ItemStack> allItems() {
        List<ItemStack> all=new ArrayList<>(cargoSnapshot());
        all.addAll(farmHarvest());
        all.addAll(expeditionLoot());
        for(EquipmentSlot slot:EquipmentSlot.values()) { var stack=owner.getItemBySlot(slot); if(!stack.isEmpty()) all.add(stack.copy()); }
        return all;
    }
    public ItemStack findFoodForRest() {
        for (ItemStack stack : cargo) {
            if (!stack.isEmpty() && stack.getUseAnimation() == UseAnim.EAT && stack.getFoodProperties(owner) != null) {
                return stack.copyWithCount(1);
            }
        }
        return ItemStack.EMPTY;
    }

    public boolean eatOne(ItemStack selected) {
        for (var iterator = cargo.iterator(); iterator.hasNext(); ) {
            ItemStack stack = iterator.next();
            if (!ItemStack.isSameItemSameComponents(stack, selected)) continue;
            ItemStack portion = stack.split(1);
            if (stack.isEmpty()) iterator.remove();
            ItemStack remainder = portion.finishUsingItem(owner.level(), owner);
            if (!remainder.isEmpty()) InventoryExchange.insert(cargo, remainder);
            return true;
        }
        return false;
    }

    /** Template extras are created before final positioning. Retain them, including intentional oversized templates. */
    public void storeInitial(ItemStack stack) { InventoryExchange.insert(cargo,stack); }
    /** No replacement or dropping: returns the exact number accepted, leaving the input untouched. */
    public int insert(ItemStack stack) {
        var p=CargoPlanner.plan(cargo,stack,settings().maxCargoSlots(),s->0,s->true,false,()->0);
        replaceCargo(p.cargo()); return p.accepted();
    }
    /** Ground/offline loot uses interest priority. Dropped victims must spawn before the cargo plan commits. */
    public int collect(ItemStack stack) {
        var policy=settings(); if(!policy.interested(stack)) return 0;
        var p=CargoPlanner.plan(cargo,stack,policy.maxCargoSlots(),policy::interest,policy::protectedItem,true,owner.getRandom()::nextDouble);
        if(!publish(p.discarded())) return 0;
        replaceCargo(p.cargo()); return p.accepted();
    }
    public int collect(ItemEntity item) {
        long now=owner.level().getGameTime(); if(now<retry.getOrDefault(item.getUUID(),Long.MIN_VALUE)) return 0;
        int accepted=collect(item.getItem());
        if(accepted<item.getItem().getCount()) {
            if(retry.size()>=128) retry.remove(retry.keySet().iterator().next());
            retry.put(item.getUUID(),now+settings().pickupRetryTicks());
        } else retry.remove(item.getUUID());
        return accepted;
    }
    /** Equipment upgrades must preserve the old piece. Cancel the upgrade if its overflow drop is rejected. */
    public boolean stashEquipment(ItemStack stack) {
        if(!owner.isAddedToLevel()) { storeInitial(stack); return true; }
        var p=CargoPlanner.plan(cargo,stack,settings().maxCargoSlots(),s->0,s->true,false,()->0);
        var overflow=stack.copyWithCount(stack.getCount()-p.accepted());
        if(!overflow.isEmpty() && (settings().protectedItem(stack) || !publish(List.of(overflow)))) return false;
        replaceCargo(p.cargo()); return true;
    }
    private boolean publish(List<ItemStack> stacks) {
        if(stacks.isEmpty()) return true;
        if(owner.level().isClientSide || owner.isRemoved() || !owner.isAddedToLevel()) return false;
        List<ItemEntity> spawned=new ArrayList<>();
        try {
            for(var stack:stacks) {
                var item=new ItemEntity(owner.level(),owner.getX(),owner.getY()+.25,owner.getZ(),stack.copy()); item.setPickUpDelay(100);
                spawned.add(item);
                if(!owner.level().addFreshEntity(item)) { spawned.forEach(ItemEntity::discard); return false; }
            }
        } catch(RuntimeException failure) {
            spawned.forEach(ItemEntity::discard);
            com.mojang.logging.LogUtils.getLogger().error("NPC cargo drop rejected; preserving previous inventory",failure); return false;
        }
        return true;
    }
    public boolean canReplaceCargo(List<ItemStack> stacks) {
        long limit = Math.max(settings().maxCargoSlots(), cargo.stream().filter(s -> !s.isEmpty()).count());
        long size = 0;
        for (ItemStack stack : stacks) if (!stack.isEmpty() && ++size > limit) return false;
        return true;
    }
    /** Commit/restore only: callers validate physical transfers before replacing cargo. */
    public void replaceCargo(List<ItemStack> stacks) { cargo.clear(); for(var stack:stacks) if(!stack.isEmpty()) cargo.add(stack.copy()); }
    public List<ItemStack> farmHarvest() { return InventoryExchange.copy(farmHarvest); }
    public boolean canCarryFarmHarvest(List<ItemStack> stacks) {
        if (!farmHarvest.isEmpty()) return false;
        var planned = InventoryExchange.copy(cargo);
        for (var stack : stacks) InventoryExchange.insert(planned, stack);
        return planned.size() <= Math.max(settings().maxCargoSlots() - expeditionLoot.size(), cargo.size());
    }
    public void storeFarmHarvest(List<ItemStack> stacks) {
        for (var stack : stacks) InventoryExchange.insert(farmHarvest, stack);
    }
    public void deliveredFarmHarvest(ItemStack selected, int count) {
        removeDelivery(farmHarvest, selected, count);
    }
    private static void removeDelivery(List<ItemStack> delivery, ItemStack selected, int count) {
        for (var iterator = delivery.iterator(); iterator.hasNext() && count > 0; ) {
            var stack = iterator.next();
            if (!ItemStack.isSameItemSameComponents(stack, selected)) continue;
            int taken = Math.min(count, stack.getCount());
            stack.shrink(taken);
            count -= taken;
            if (stack.isEmpty()) iterator.remove();
        }
    }
    public void releaseFarmHarvest() {
        for (var stack : farmHarvest) InventoryExchange.insert(cargo, stack);
        farmHarvest.clear();
    }
    public boolean hasExpeditionLoot() { return !expeditionLoot.isEmpty(); }
    public List<ItemStack> expeditionLoot() { return InventoryExchange.copy(expeditionLoot); }
    public void storeExpeditionLoot(List<ItemStack> stacks) {
        int limit = Math.max(0, settings().maxCargoSlots() - cargo.size() - farmHarvest.size());
        for (var stack : stacks) {
            var plan = CargoPlanner.plan(expeditionLoot, stack, limit, unused -> 0, unused -> true, false, () -> 0);
            expeditionLoot.clear();
            expeditionLoot.addAll(plan.cargo());
        }
    }
    public void deliveredExpeditionLoot(ItemStack selected, int count) {
        removeDelivery(expeditionLoot, selected, count);
    }
    public void releaseExpeditionLoot() {
        for (var stack : expeditionLoot) InventoryExchange.insert(cargo, stack);
        expeditionLoot.clear();
    }
    public List<ItemStack> drainCargo() {
        releaseFarmHarvest();
        releaseExpeditionLoot();
        var result = cargoSnapshot();
        cargo.clear();
        return result;
    }
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("tnpcInventory", saveItems(cargo, registries));
        tag.put("tnpcFarmHarvest", saveItems(farmHarvest, registries));
        tag.put("tnpcExpeditionLoot", saveItems(expeditionLoot, registries));
    }

    private static ListTag saveItems(List<ItemStack> items, HolderLookup.Provider registries) {
        var list = new ListTag();
        for (var stack : items) if (!stack.isEmpty()) list.add(stack.save(registries));
        return list;
    }

    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        retry.clear();
        loadItems(cargo, tag.getList("tnpcInventory", Tag.TAG_COMPOUND), registries);
        loadItems(farmHarvest, tag.getList("tnpcFarmHarvest", Tag.TAG_COMPOUND), registries);
        loadItems(expeditionLoot, tag.getList("tnpcExpeditionLoot", Tag.TAG_COMPOUND), registries);
    }

    private static void loadItems(List<ItemStack> items, ListTag stored, HolderLookup.Provider registries) {
        items.clear();
        for (var entry : stored) {
            var stack = ItemStack.parseOptional(registries, (CompoundTag)entry);
            if (!stack.isEmpty()) items.add(stack);
        }
    }
}
