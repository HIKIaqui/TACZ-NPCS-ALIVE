package mod.cdv.tnpc.entity;

import java.util.ArrayList;
import java.util.List;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Notice;
import mod.cdv.tnpc.reputation.FactionExposure;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

/** Shares damage locations and sightings when a living NPC finishes its warning. */
public final class PlayerCombatAlerts {
    private PlayerCombatAlerts() {}

    public static void damaged(AutoGunOperator npc, Notice notice) {
        long now = npc.level().getGameTime();
        var memory = npc.getPlayerAlert();
        boolean startNotice = memory.tookDamage(notice, now, duration(npc));
        npc.becomeAlert();

        if (startNotice) {
            AutoGunOperator nearest = nearestAlly(npc);
            if (nearest != null) memory.schedule(notice, now, delayTicks(npc, nearest));
        }
    }

    public static void reportSighting(AutoGunOperator npc, Notice notice) {
        if (!NpcBehaviorConfig.combatAwarenessFor(npc.getTemplateId()).allyAlert().reportReacquisition()) return;
        var memory = npc.getPlayerAlert();
        if (memory.updatePendingNotice(notice)) return;

        AutoGunOperator nearest = nearestAlly(npc);
        if (nearest != null) memory.schedule(notice, notice.observedAt(), delayTicks(npc, nearest));
    }

    public static void transferOnHitKill(AutoGunOperator victim, Notice notice) {
        if (!NpcBehaviorConfig.combatAwarenessFor(victim.getTemplateId()).allyAlert().transferOnHitKill()) return;
        AutoGunOperator nearest = nearestAlly(victim);
        if (nearest == null) return;
        long now = nearest.level().getGameTime();
        nearest.getPlayerAlert().schedule(notice, notice.observedAt(), delayTicks(victim, nearest));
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
        double radius = NpcBehaviorConfig.perceptionFor(victim.getTemplateId()).allyAlertRadius();
        if (radius == 0 || player.isCreative() || !(victim.level() instanceof ServerLevel level)) return false;
        double radiusSqr = radius * radius;
        var witnesses = new ArrayList<AutoGunOperator>(1);
        level.getEntities(EntityTypeTest.forClass(AutoGunOperator.class), victim.getBoundingBox().inflate(radius),
            ally -> ally != victim && ally.isAlive() && victim.distanceToSqr(ally) <= radiusSqr
                && ally.isAlliedTo(victim) && !ally.isOpposedTo(victim) && FactionExposure.canIdentifyAt(ally, player, origin),
            witnesses, 1);
        return !witnesses.isEmpty();
    }

    public static long delayTicks(AutoGunOperator source, AutoGunOperator ally) {
        double ticksPerBlock = NpcBehaviorConfig.combatAwarenessFor(source.getTemplateId()).allyAlert().secondsPerBlock() * 20.0;
        return (long) Math.ceil(source.distanceTo(ally) * ticksPerBlock);
    }

    private static int duration(AutoGunOperator npc) {
        return NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).alertDurationTicks();
    }

    public static boolean inAlertRange(AutoGunOperator npc, AutoGunOperator ally) {
        double radius = NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).allyAlertRadius();
        return radius > 0 && ally.level() == npc.level() && npc.distanceToSqr(ally) <= radius * radius;
    }

    public static List<AutoGunOperator> nearbyAllies(AutoGunOperator npc) {
        double radius = NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).allyAlertRadius();
        if (radius == 0 || !(npc.level() instanceof ServerLevel level)) return List.of();
        double radiusSqr = radius * radius;
        return level.getEntitiesOfClass(AutoGunOperator.class, npc.getBoundingBox().inflate(radius),
            ally -> ally != npc && ally.isAlive() && npc.distanceToSqr(ally) <= radiusSqr
                && ally.isAlliedTo(npc) && !ally.isOpposedTo(npc));
    }

    private static AutoGunOperator nearestAlly(AutoGunOperator npc) {
        double radius = NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).allyAlertRadius();
        if (radius == 0 || !(npc.level() instanceof ServerLevel level)) return null;
        double radiusSqr = radius * radius;
        AutoGunOperator nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int tied = 0;
        for (AutoGunOperator ally : level.getEntitiesOfClass(AutoGunOperator.class, npc.getBoundingBox().inflate(radius),
                candidate -> candidate != npc && candidate.isAlive())) {
            double distance = npc.distanceToSqr(ally);
            if (!(distance <= radiusSqr) || distance > nearestDistance || !ally.isAlliedTo(npc) || ally.isOpposedTo(npc)) continue;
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
