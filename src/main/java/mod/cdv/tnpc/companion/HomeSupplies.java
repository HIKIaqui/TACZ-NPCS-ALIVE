package mod.cdv.tnpc.companion;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

public final class HomeSupplies {
    static final int REACH = 3;

    private HomeSupplies() {}

    static List<BlockPos> nearbyChests(ServerLevel level, HomeRoom.Bounds bounds, int floorY) {
        return nearbyChests(level, bounds, floorY, REACH);
    }

    static List<BlockPos> nearbyChests(ServerLevel level, HomeRoom.Bounds bounds, int floorY, int radius) {
        var found = new ArrayList<BlockPos>();
        for (int x = (bounds.minX() - radius) >> 4; x <= (bounds.maxX() + radius) >> 4; x++) {
            for (int z = (bounds.minZ() - radius) >> 4; z <= (bounds.maxZ() + radius) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var blockEntity : chunk.getBlockEntities().values()) {
                    BlockPos pos = blockEntity.getBlockPos();
                    if (blockEntity instanceof ChestBlockEntity && Math.abs(pos.getY() - floorY) <= radius
                        && bounds.contains(pos, radius)) found.add(pos);
                }
            }
        }
        return found;
    }

    @Nullable public static Container chest(ServerLevel level, BlockPos pos) {
        if (!available(level, pos)) return null;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock chest)) return null;
        if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
            && !available(level, pos.relative(ChestBlock.getConnectedDirection(state)))) return null;
        return ChestBlock.getContainer(chest, state, level, pos, false);
    }

    private static boolean available(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)
            || chest.getLootTable() != null) return false;
        return chest.saveWithoutMetadata(level.registryAccess()).getString("Lock").isEmpty();
    }

    static boolean containsItem(@Nullable Container chest, ItemStack sample) {
        if (chest == null) return false;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (chest.getItem(slot).is(sample.getItem())) return true;
        }
        return false;
    }

    static boolean acceptsHarvest(@Nullable Container chest, ItemStack stack) {
        return containsItem(chest, stack) && hasSpace(chest, stack);
    }

    public static boolean hasSpace(@Nullable Container chest, ItemStack stack) {
        if (chest == null) return false;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (space(chest, slot, stack) > 0) return true;
        }
        return false;
    }

    private static int space(Container chest, int slot, ItemStack stack) {
        var current = chest.getItem(slot);
        if (!chest.canPlaceItem(slot, stack)
            || (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, stack))) return 0;
        return Math.max(0, chest.getMaxStackSize(stack) - current.getCount());
    }

    static int storeHarvest(Container chest, ItemStack stack) {
        return containsItem(chest, stack) ? store(chest, stack) : 0;
    }

    public static int store(Container chest, ItemStack stack) {
        int moved = 0;
        // Fill matching stacks before allocating an empty slot.
        for (boolean empty : new boolean[]{false, true}) {
            for (int slot = 0; slot < chest.getContainerSize() && moved < stack.getCount(); slot++) {
                var current = chest.getItem(slot);
                if (current.isEmpty() != empty) continue;
                int amount = Math.min(space(chest, slot, stack), stack.getCount() - moved);
                if (amount == 0) continue;
                chest.setItem(slot, stack.copyWithCount(current.getCount() + amount));
                moved += amount;
            }
        }
        if (moved != 0) chest.setChanged();
        return moved;
    }

    static int torchSlot(Container chest) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (chest.getItem(slot).is(Items.TORCH)) return slot;
        }
        return -1;
    }
}
