package mod.cdv.tnpc.entity.ai;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mod.cdv.tnpc.companion.CompanionCombat;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.data.NpcBehaviorConfig.CombatAiType;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.PlayerCombatAlerts;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A small, transient group led by the first participating observer. */
public final class TacticalCombat {
    private static final int SIGHTING_INTERVAL = 8;
    private static final int REPORT_INTERVAL = 12;
    private static final int AREA_CHECK_INTERVAL = 24;
    private static final int CONTACT_TIMEOUT = 120;
    private static final int MAX_SUPPORT = 2;
    private static final double GUARD_DISTANCE_SQR = 2.25;

    public enum Action { HOLD, GUARD, FLANK, INTERCEPT, ADVANCE }
    public record Order(Action action, Vec3 lookAt, @Nullable BlockPos destination, @Nullable BlockPos avoidCenter) {}
    private record Sighting(Vec3 feet, Vec3 eyes, long tick) {}

    private final AutoGunOperator npc;
    private Squad squad;
    private long nextJoinAttempt;
    private UUID lastAttemptTarget;
    private Order order;

    public TacticalCombat(AutoGunOperator npc) { this.npc = npc; }

    @Nullable public Order order() { return order; }
    public boolean active() { return squad != null; }

    public boolean advancingOn(LivingEntity target) {
        if (squad == null || !squad.advancing || !squad.target.equals(target.getUUID())) return false;
        if (squad.leader == npc) return true;
        Support member = squad.support.get(npc);
        return member != null && member.current != null && member.current.action() == Action.ADVANCE;
    }

    public void tick(@Nullable LivingEntity observed, long now, CombatAiType type) {
        order = null;
        if (type != CombatAiType.TACTICAL_SEEKER) {
            leave();
            return;
        }

        LivingEntity current = npc.getTarget();
        if (squad != null && (!squad.active(now) || (current != null && !squad.target.equals(current.getUUID()))
            || (squad.leader != npc && (!npc.isAlliedTo(squad.leader) || npc.isOpposedTo(squad.leader))))) leave();
        if (squad == null && observed != null
            && (now >= nextJoinAttempt || !observed.getUUID().equals(lastAttemptTarget))) {
            lastAttemptTarget = observed.getUUID();
            nextJoinAttempt = now + AREA_CHECK_INTERVAL;
            joinOrLead(observed, now);
        }
        if (squad == null) return;
        if (squad.leader == npc) {
            squad.tickLeader(observed, now);
            order = squad.leaderOrder(observed != null, now);
        } else {
            Support support = squad.support.get(npc);
            if (support == null) {
                squad = null;
                return;
            }
            support.receive(now);
            order = support.current;
            if (order == null && observed != null) order = new Order(Action.HOLD, observed.getEyePosition(), null, null);
            // Once the advance starts, an ally with direct contact uses its normal attack goal.
            if (current != null && order != null
                && (order.action() == Action.ADVANCE || reachedMovingPosition(order, now))) order = null;
            if (order != null && current == null) npc.becomeAlertFor(20);
        }
    }

    private boolean reachedMovingPosition(Order command, long now) {
        return now - squad.areaSince < SIGHTING_INTERVAL * 2
            && (command.action() == Action.FLANK || command.action() == Action.INTERCEPT)
            && npc.distanceToSqr(Vec3.atBottomCenterOf(command.destination())) <= GUARD_DISTANCE_SQR;
    }

    public void pathFailed(Order failed, long now) {
        if (squad == null || failed.action() != Action.GUARD) return;
        Support member = squad.support.get(npc);
        if (member != null && failed.destination().equals(member.exit)) {
            member.blockedExit = member.exit;
            member.retryExitAt = now + AREA_CHECK_INTERVAL * 2L;
            member.exit = null;
        }
    }

    private void joinOrLead(LivingEntity observed, long now) {
        var allies = PlayerCombatAlerts.nearbyAllies(npc);
        for (AutoGunOperator ally : allies) {
            Squad other = ally.getTacticalCombat().squad;
            if (other != null && other.target.equals(observed.getUUID()) && other.active(now)
                && PlayerCombatAlerts.inAlertRange(other.leader, npc)) {
                other.add(npc);
                return;
            }
        }
        squad = new Squad(npc, observed, now);
    }

    private void leave() {
        if (squad != null && squad.leader != npc) squad.support.remove(npc);
        squad = null;
    }

    private static final class Support {
        private Order current;
        private Order inTransit;
        private long arrivesAt;
        private BlockPos exit;
        private BlockPos blockedExit;
        private long retryExitAt;

        void receive(long now) {
            if (inTransit == null || now < arrivesAt) return;
            current = inTransit;
            inTransit = null;
        }

        void send(Order update, long now, long delay) {
            receive(now);
            if (inTransit != null) return;
            inTransit = update;
            arrivesAt = now + delay;
            receive(now);
        }

        void advance(Order update) {
            current = update;
            inTransit = null;
        }
    }

    private static final class Squad {
        private final AutoGunOperator leader;
        private final UUID target;
        private final Map<AutoGunOperator, Support> support = new LinkedHashMap<>();
        private Sighting latest;
        private Sighting previous;
        private long lastContact;
        private long areaSince;
        private long nextAreaScan;
        private long nextReport;
        private long replanAt;
        private BlockPos center;
        private TacticalArea.Exits exits;
        private boolean advancing;

        Squad(AutoGunOperator leader, LivingEntity observed, long now) {
            this.leader = leader;
            this.target = observed.getUUID();
            see(observed, now);
        }

        boolean active(long now) {
            return leader.getTacticalCombat().squad == this && leader.isAlive() && !leader.isRemoved()
                && now - lastContact <= CONTACT_TIMEOUT;
        }

        void add(AutoGunOperator ally) {
            var tactics = ally.getTacticalCombat();
            if (support.size() >= MAX_SUPPORT || tactics.squad != null) return;
            support.put(ally, new Support());
            tactics.squad = this;
        }

        void tickLeader(@Nullable LivingEntity observed, long now) {
            if (observed == null) return;
            see(observed, now);
            boolean settled = now - areaSince >= SIGHTING_INTERVAL * 2;
            if (settled && now >= nextAreaScan && !advancing) {
                nextAreaScan = now + AREA_CHECK_INTERVAL;
                exits = TacticalArea.inspect((ServerLevel) leader.level(), center);
            }
            if (now < nextReport) return;
            nextReport = now + REPORT_INTERVAL;
            support.entrySet().removeIf(entry -> !eligible(entry.getKey(), observed));
            for (AutoGunOperator ally : PlayerCombatAlerts.nearbyAllies(leader)) {
                if (support.size() == MAX_SUPPORT) break;
                if (eligible(ally, observed)) add(ally);
            }

            if (settled && exits != null && !advancing) {
                assignExits(now);
                if (exits.allKnownAndCoverable() && exits.positions().stream().allMatch(this::covered)) {
                    advancing = true;
                    // Each member already has its assignment and position. Release on the same server tick.
                    support.values().forEach(member -> member.advance(advanceOrder()));
                    return;
                }
            }

            int index = 0;
            for (var entry : support.entrySet()) {
                Order update = advancing ? advanceOrder() : supportOrder(entry.getValue(), index++, settled);
                entry.getValue().send(update, now, PlayerCombatAlerts.delayTicks(leader, entry.getKey()));
            }
        }

        private boolean eligible(AutoGunOperator ally, LivingEntity observed) {
            LivingEntity current = ally.getTarget();
            return ally.isAlive() && !ally.isRemoved() && !ally.isNoAi()
                && PlayerCombatAlerts.inAlertRange(leader, ally) && ally.isAlliedTo(leader) && !ally.isOpposedTo(leader)
                && (current == null || current == observed)
                && NpcBehaviorConfig.combatAwarenessFor(ally.getTemplateId()).combatAiType() == CombatAiType.TACTICAL_SEEKER
                && (ally.getTacticalCombat().squad == null || ally.getTacticalCombat().squad == this)
                && CompanionCombat.acquires(ally, observed);
        }

        private void see(LivingEntity observed, long now) {
            lastContact = now;
            if (latest != null && now - latest.tick() < SIGHTING_INTERVAL) return;
            previous = latest;
            latest = new Sighting(observed.position(), observed.getEyePosition(), now);
            if (center == null || latest.feet().distanceToSqr(Vec3.atBottomCenterOf(center)) > 16) {
                center = BlockPos.containing(latest.feet());
                areaSince = now;
                nextAreaScan = now;
                exits = null;
                advancing = false;
                support.values().forEach(member -> member.exit = null);
            }
        }

        private void assignExits(long now) {
            if (now >= replanAt) {
                replanAt = now + NpcBehaviorConfig.combatAwarenessFor(leader.getTemplateId()).tacticalMaxWaitTicks();
                support.values().forEach(member -> {
                    if (member.exit != null && !covered(member.exit)) member.exit = null;
                });
            }

            Set<BlockPos> assigned = new HashSet<>();
            for (Support member : support.values()) {
                if (member.exit != null && exits.positions().contains(member.exit)) assigned.add(member.exit);
                else member.exit = null;
            }
            for (var entry : support.entrySet()) {
                Support member = entry.getValue();
                if (member.exit != null) continue;
                AutoGunOperator ally = entry.getKey();
                member.exit = exits.positions().stream().filter(exit -> !assigned.contains(exit))
                    .filter(exit -> !exit.equals(member.blockedExit) || now >= member.retryExitAt)
                    .min(Comparator.comparingDouble(exit -> ally.distanceToSqr(Vec3.atBottomCenterOf(exit)))).orElse(null);
                if (member.exit != null) assigned.add(member.exit);
            }
        }

        private boolean covered(BlockPos exit) {
            return support.entrySet().stream().anyMatch(entry -> {
                AutoGunOperator ally = entry.getKey();
                Support member = entry.getValue();
                return ally.isAlive() && member.current != null && member.current.action() == Action.GUARD
                    && exit.equals(member.current.destination()) && ally.distanceToSqr(Vec3.atBottomCenterOf(exit)) <= GUARD_DISTANCE_SQR;
            });
        }

        private Order supportOrder(Support member, int index, boolean settled) {
            if (settled) {
                return member.exit == null ? new Order(Action.HOLD, latest.eyes(), null, null)
                    : new Order(Action.GUARD, latest.eyes(), member.exit, center);
            }

            if (index == 1 && previous != null) {
                Vec3 prediction = TacticalArea.predict(previous.feet(), latest.feet(), latest.tick() - previous.tick());
                if (!prediction.equals(latest.feet())) {
                    return new Order(Action.INTERCEPT, latest.eyes(), BlockPos.containing(prediction), null);
                }
            }
            Vec3 toward = latest.feet().subtract(leader.position()).multiply(1, 0, 1).normalize();
            Vec3 lateral = new Vec3(-toward.z, 0, toward.x).scale(index == 0 ? 6 : -6);
            return new Order(Action.FLANK, latest.eyes(), BlockPos.containing(latest.feet().add(lateral)), center);
        }

        Order leaderOrder(boolean visible, long now) {
            boolean moving = previous != null && now - areaSince < SIGHTING_INTERVAL * 2
                && previous.feet().distanceToSqr(latest.feet()) > 1;
            if (visible && (advancing || moving)) return null;
            return new Order(Action.HOLD, latest.eyes(), null, null);
        }

        private Order advanceOrder() {
            return new Order(Action.ADVANCE, latest.eyes(), BlockPos.containing(latest.feet()), null);
        }
    }
}
