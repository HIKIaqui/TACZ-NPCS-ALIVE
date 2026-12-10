package mod.cdv.tnpc.companion;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

final class HomeSupplies {
    static final int REACH = 3;

    private HomeSupplies() {}

    static List<BlockPos> nearbyChests(ServerLevel level, HomeRoom.Bounds bounds, int floorY) {
        var found = new ArrayList<BlockPos>();
        for (int x = (bounds.minX() - REACH) >> 4; x <= (bounds.maxX() + REACH) >> 4; x++) {
            for (int z = (bounds.minZ() - REACH) >> 4; z <= (bounds.maxZ() + REACH) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var blockEntity : chunk.getBlockEntities().values()) {
                    BlockPos pos = blockEntity.getBlockPos();
                    if (blockEntity instanceof ChestBlockEntity && Math.abs(pos.getY() - floorY) <= REACH
                        && bounds.contains(pos, REACH)) found.add(pos);
                }
            }
        }
        return found;
    }

    @Nullable static Container chest(ServerLevel level, BlockPos pos) {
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

    static int torchSlot(Container chest) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (chest.getItem(slot).is(Items.TORCH)) return slot;
        }
        return -1;
    }
}
