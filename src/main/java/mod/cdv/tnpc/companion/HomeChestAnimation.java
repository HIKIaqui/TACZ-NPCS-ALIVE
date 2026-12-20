package mod.cdv.tnpc.companion;

import java.util.HashMap;
import java.util.Map;
import mod.cdv.tnpc.TNPC;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

@EventBusSubscriber(modid = TNPC.MODID)
public final class HomeChestAnimation {
    private static final int OPEN_TICKS = 12;
    private static final int LID_EVENT = 1;

    private record OpenLid(ChestBlockEntity chest, long closesAt) {}
    private static final Map<ServerLevel, Map<BlockPos, OpenLid>> pending = new HashMap<>();

    private HomeChestAnimation() {}

    public static void open(ServerLevel level, BlockPos pos, Container inventory) {
        if (!level.hasChunkAt(pos)) return;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock)) return;
        long closesAt = level.getGameTime() + OPEN_TICKS;
        openAt(level, pos, inventory, closesAt);
        if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE && inventory instanceof CompoundContainer) {
            openAt(level, pos.relative(ChestBlock.getConnectedDirection(state)), inventory, closesAt);
        }
    }

    private static void openAt(ServerLevel level, BlockPos pos, Container inventory, long closesAt) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)) return;
        if (inventory != chest && !(inventory instanceof CompoundContainer pair && pair.contains(chest))) return;
        var lids = pending.computeIfAbsent(level, key -> new HashMap<>());
        var previous = lids.put(pos.immutable(), new OpenLid(chest, closesAt));
        if (previous == null || previous.chest() != chest) {
            // Animate the lid without changing the real opener count or trapped chest power.
            level.blockEvent(pos, chest.getBlockState().getBlock(), LID_EVENT,
                Math.max(1, ChestBlockEntity.getOpenCount(level, pos)));
        }
    }

    @SubscribeEvent
    public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var lids = pending.get(level);
        if (lids == null) return;
        long now = level.getGameTime();

        for (var iterator = lids.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var lid = entry.getValue();
            if (now < lid.closesAt()) continue;
            iterator.remove();
            BlockPos pos = entry.getKey();
            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) == lid.chest()) {
                level.blockEvent(pos, lid.chest().getBlockState().getBlock(), LID_EVENT,
                    ChestBlockEntity.getOpenCount(level, pos));
            }
        }
        if (lids.isEmpty()) pending.remove(level);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        pending.remove(event.getLevel());
    }
}
