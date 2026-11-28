package mod.cdv.tnpc.entity;

import java.util.List;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Notice;
import mod.cdv.tnpc.reputation.FactionExposure;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Sends a player's damage location when a living NPC finishes its warning. */
public final class PlayerCombatAlerts {
    private PlayerCombatAlerts() {}

    public static void damaged(AutoGunOperator npc, Notice notice) {
        long now = npc.level().getGameTime();
        var memory = npc.getPlayerAlert();
        boolean startNotice = memory.tookDamage(notice, now, duration(npc));
        npc.becomeAlert();

        if (startNotice) {
            AutoGunOperator nearest = nearestAlly(npc);
            if (nearest != null) memory.schedule(notice, now, npc.distanceTo(nearest));
        }
    }

    public static void reportSighting(AutoGunOperator npc, Notice notice) {
        var memory = npc.getPlayerAlert();
        if (memory.updatePendingNotice(notice)) return;

        AutoGunOperator nearest = nearestAlly(npc);
        if (nearest != null) memory.schedule(notice, notice.observedAt(), npc.distanceTo(nearest));
    }

    public static void transferOnHitKill(AutoGunOperator victim, Notice notice) {
        AutoGunOperator nearest = nearestAlly(victim);
        if (nearest == null) return;
        long now = nearest.level().getGameTime();
        nearest.getPlayerAlert().schedule(notice, notice.observedAt(), victim.distanceTo(nearest));
        receive(nearest, notice, now);
    }

    public static void tick(AutoGunOperator npc, long now) {
        if (!npc.isAlive()) return;
        Notice notice = npc.getPlayerAlert().takeDueNotice(now);
        if (notice == null) return;
        for (AutoGunOperator ally : nearbyAllies(npc)) receive(ally, notice, now);
    }

    private static void receive(AutoGunOperator ally, Notice notice, long now) {
        ally.getPlayerAlert().rememberNotice(notice, now, duration(ally));
        ally.becomeAlert();
    }

    public static boolean hasWitness(AutoGunOperator victim, ServerPlayer player, Vec3 origin) {
        return nearbyAllies(victim).stream().anyMatch(ally -> FactionExposure.canIdentifyAt(ally, player, origin));
    }

    private static int duration(AutoGunOperator npc) {
        return NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).alertDurationTicks();
    }

    private static List<AutoGunOperator> nearbyAllies(AutoGunOperator npc) {
        double radius = NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).allyAlertRadius();
        if (radius == 0 || !(npc.level() instanceof ServerLevel level)) return List.of();
        return level.getEntitiesOfClass(AutoGunOperator.class, npc.getBoundingBox().inflate(radius),
            ally -> ally != npc && ally.isAlive() && npc.distanceToSqr(ally) <= radius * radius
                && ally.isAlliedTo(npc) && !ally.isOpposedTo(npc));
    }

    private static AutoGunOperator nearestAlly(AutoGunOperator npc) {
        AutoGunOperator nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int tied = 0;
        for (AutoGunOperator ally : nearbyAllies(npc)) {
            double distance = npc.distanceToSqr(ally);
            if (distance < nearestDistance) {
                nearest = ally;
                nearestDistance = distance;
                tied = 1;
            } else if (distance == nearestDistance && npc.getRandom().nextInt(++tied) == 0) {
                nearest = ally;
            }
        }
        return nearest;
    }
}
