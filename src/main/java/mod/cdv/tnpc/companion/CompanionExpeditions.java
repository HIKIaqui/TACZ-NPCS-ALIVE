package mod.cdv.tnpc.companion;

import mod.cdv.tnpc.TNPC;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.offline.OfflineLoot;
import mod.cdv.tnpc.travel.NpcTravel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerWakeUpEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = TNPC.MODID)
public final class CompanionExpeditions {
    private static final String DEPARTURE = "scavengingDeparture";
    private static final String SLEEPS = "tnpcExpeditionSleep";

    private CompanionExpeditions() {}

    @Nullable static String start(AutoGunOperator npc, ServerPlayer player, ServerLevel level) {
        var home = CompanionHomes.home(npc);
        if (home == null || !home.dimension().equals(level.dimension())) return "Take me back to my home first.";
        if (npc.getNpcInventory().hasExpeditionLoot()) return "I still have supplies to put away from the last trip.";
        if (waypoint(npc) != null) return "I'm already on my way out.";
        var chest = HomeChestOrders.target(npc, HomeChestOrders.Purpose.LOOT);
        if (chest == null || HomeSupplies.chest(level, chest) == null) return "Show me a chest for the supplies first.";
        if (!canDepart(npc)) return "I can't leave safely right now.";
        var biome = OfflineLoot.biomeAt(npc);
        if (!OfflineLoot.hasPools(biome)) return "I don't know what supplies I could find around here.";
        var target = findExit(npc, level, home);
        if (target == null) return "I can't find a clear way out to look for supplies.";

        CompanionHomes.startScavenging(npc);
        var order = new CompoundTag();
        order.putLong("target", target.asLong());
        order.putLong("sleep", sleeps(player));
        order.putLong("seed", npc.getRandom().nextLong());
        if (biome != null) order.putString("biome", biome.toString());
        CompanionHomes.data(npc).put(DEPARTURE, order);
        return null;
    }

    @Nullable private static BlockPos findExit(AutoGunOperator npc, ServerLevel level, GlobalPos home) {
        var bounds = CompanionHomes.bounds(npc);
        for (int attempt = 0; attempt < 16; attempt++) {
            Vec3 nearby = LandRandomPos.getPos(npc, 16, 4);
            if (nearby == null || npc.distanceToSqr(nearby) < 16) continue;
            BlockPos pos = BlockPos.containing(nearby);
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || CompanionHomes.insideHome(level, home, bounds, pos)) continue;
            var path = npc.getNavigation().createPath(pos, 0);
            if (path != null && path.canReach()) return path.getTarget();
        }
        return null;
    }

    @Nullable public static GlobalPos waypoint(AutoGunOperator npc) {
        var home = CompanionHomes.home(npc);
        var order = CompanionHomes.data(npc).getCompound(DEPARTURE);
        return home == null || !order.contains("target", Tag.TAG_LONG) ? null
            : GlobalPos.of(home.dimension(), BlockPos.of(order.getLong("target")));
    }

    static void clearDeparture(AutoGunOperator npc) {
        CompanionHomes.data(npc).remove(DEPARTURE);
    }

    private static boolean canDepart(AutoGunOperator npc) {
        return npc.isAlive() && !npc.isNoAi() && npc.getTarget() == null && !npc.isOnAlert()
            && !npc.isOnFire() && !npc.isPassenger() && !npc.isVehicle() && !npc.isLeashed();
    }

    public static boolean depart(AutoGunOperator npc, ServerLevel level, boolean unloaded) {
        return depart(npc, level, unloaded, ownerSlept(npc));
    }

    private static boolean depart(AutoGunOperator npc, ServerLevel level, boolean unloaded, boolean slept) {
        var home = CompanionHomes.home(npc);
        var owner = Companions.owner(npc);
        if (home == null || owner == null || waypoint(npc) == null || !home.dimension().equals(level.dimension())
            || (unloaded ? npc.getHealth() <= 0 : !slept && !canDepart(npc)) || NpcConversations.partner(npc) != null) return false;
        var order = CompanionHomes.data(npc).getCompound(DEPARTURE);
        return NpcTravel.departExpedition(npc, level, unloaded, home, owner,
            order.contains("biome", Tag.TAG_STRING) ? ResourceLocation.tryParse(order.getString("biome")) : null,
            order.getLong("seed"), slept);
    }

    static void tick(AutoGunOperator npc) {
        if (!(npc.level() instanceof ServerLevel level) || !npc.isAlive() || waypoint(npc) == null) return;
        if (ownerSlept(npc)) depart(npc, level, false, true);
    }

    private static boolean ownerSlept(AutoGunOperator npc) {
        var owner = Companions.leader(npc);
        return owner != null && sleeps(owner) != CompanionHomes.data(npc).getCompound(DEPARTURE).getLong("sleep");
    }

    private static long sleeps(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getLong(SLEEPS);
    }

    @SubscribeEvent
    public static void wokeUp(PlayerWakeUpEvent event) {
        // The completed-night path calls stopSleepInBed(false, false).
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isSleeping()
            || event.wakeImmediately() || event.updateLevel()) return;
        var data = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        data.putLong(SLEEPS, sleeps(player) + 1);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, data);
        NpcTravel.returnExpeditionsFor(player.server, player.getUUID());
    }
}
