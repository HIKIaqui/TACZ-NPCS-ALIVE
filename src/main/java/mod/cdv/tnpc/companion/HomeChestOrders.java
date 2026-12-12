package mod.cdv.tnpc.companion;

import mod.cdv.tnpc.TNPC;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = TNPC.MODID)
public final class HomeChestOrders {
    enum Purpose {
        FARM("farmChest"), LOOT("lootChest");

        final String key;
        Purpose(String key) { this.key = key; }
    }

    private static final String SELECTION = "tnpcSelectHomeChest";

    private HomeChestOrders() {}

    static void begin(AutoGunOperator npc, ServerPlayer player, Purpose purpose) {
        var selection = new CompoundTag();
        selection.putUUID("npc", npc.getUUID());
        selection.putString("dimension", player.level().dimension().location().toString());
        selection.putBoolean("farm", purpose == Purpose.FARM);
        player.getPersistentData().put(SELECTION, selection);
        player.displayClientMessage(Component.literal(purpose == Purpose.FARM
            ? "Show me where to leave the harvest. Sneak and right-click the chest with an empty hand."
            : "Show me where to leave the supplies. Sneak and right-click the chest with an empty hand."), false);
    }

    @Nullable static BlockPos target(AutoGunOperator npc, Purpose purpose) {
        var home = CompanionHomes.data(npc);
        return home.contains(purpose.key, Tag.TAG_LONG) ? BlockPos.of(home.getLong(purpose.key)) : null;
    }

    static void clear(AutoGunOperator npc, ServerPlayer player, Purpose purpose) {
        CompanionHomes.data(npc).remove(purpose.key);
        var pending = player.getPersistentData().getCompound(SELECTION);
        if (pending.hasUUID("npc") && pending.getUUID("npc").equals(npc.getUUID())
            && pending.getBoolean("farm") == (purpose == Purpose.FARM)) player.getPersistentData().remove(SELECTION);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void click(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getLevel() instanceof ServerLevel level)
            || event.getHand() != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !event.getItemStack().isEmpty()) return;
        var selection = player.getPersistentData().getCompound(SELECTION);
        if (!selection.hasUUID("npc") || !(level.getBlockState(event.getPos()).getBlock() instanceof net.minecraft.world.level.block.ChestBlock))
            return;
        var dimension = level.dimension().location().toString();
        if (!dimension.equals(selection.getString("dimension"))
            || !(level.getEntity(selection.getUUID("npc")) instanceof AutoGunOperator npc) || !Companions.owns(npc, player)) {
            player.getPersistentData().remove(SELECTION);
            player.displayClientMessage(Component.literal("Ask your follower to set the chest again."), false);
            return;
        }
        var home = CompanionHomes.home(npc);
        var pos = event.getPos();
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (home == null || !home.dimension().equals(level.dimension()) || !level.mayInteract(player, pos)
            || HomeSupplies.chest(level, pos) == null) {
            player.displayClientMessage(Component.literal("I need an accessible chest in the same dimension as my home."), false);
            return;
        }
        var purpose = selection.getBoolean("farm") ? Purpose.FARM : Purpose.LOOT;
        CompanionHomes.data(npc).putLong(purpose.key, pos.asLong());
        player.getPersistentData().remove(SELECTION);
        player.displayClientMessage(Component.literal(purpose == Purpose.FARM ? "Farming chest set." : "Loot chest set."), false);
    }
}
