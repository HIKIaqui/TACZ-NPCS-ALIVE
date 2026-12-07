package mod.cdv.tnpc.entity.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import mod.cdv.tnpc.companion.CompanionCombat;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.data.NpcBehaviorConfig.CombatAiType;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.PlayerCombatAlerts;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Focus;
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
    private static final int LOST_SIGHT_SEARCH_TICKS = 40;
    private static final int CONTACT_TIMEOUT = 120;
    private static final int SEARCH_APPROACH_TIMEOUT = 80;
    private static final int MELEE_RETREAT_TICKS = 12;
    private static final double MELEE_RESET_DISTANCE_SQR = 16.0;
    private static final double CLOSE_RETREAT_DISTANCE_SQR = 9.0;
    public static final double POST_DISTANCE_SQR = 2.25;
    private static final double FALL_BACK_DISTANCE_SQR = 25.0;
    private static final double PRESS_DISTANCE_SQR = 64.0;

    public enum Action { HOLD, PRESS, FALL_BACK, GUARD, RALLY, FLANK, INTERCEPT, ADVANCE }
    public record Order(Action action, Vec3 lookAt, @Nullable BlockPos destination, @Nullable BlockPos avoidCenter) {}
    private record Sighting(Vec3 feet, Vec3 eyes, long tick) {}

    private final AutoGunOperator npc;
    private Squad squad;
    private long nextJoinAttempt;
    private UUID lastAttemptTarget;
    private Order order;
    private long meleeRetreatUntil;
    private long nextMeleeAttack;
    private boolean supportingRetreat;

    public TacticalCombat(AutoGunOperator npc) { this.npc = npc; }

    @Nullable public Order order() { return order; }
    public boolean active() { return squad != null; }

    @Nullable
    public Focus searchFocus() { return squad != null && squad.leader == npc ? squad.searchFocus : null; }

    public void finishSearch(Focus completed) {
        if (completed == searchFocus()) leave();
    }

    public boolean maySwing(long now) { return now >= nextMeleeAttack; }

    public void swungInMelee(long now, int attackInterval) {
        meleeRetreatUntil = now + MELEE_RETREAT_TICKS;
        nextMeleeAttack = now + attackInterval;
    }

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
            order = squad.leaderOrder(observed);
        } else {
            Support support = squad.support.get(npc);
            if (support == null) {
                squad = null;
                return;
            }
            support.receive(now);
            order = support.current;
            if (order == null && observed != null) order = new Order(Action.HOLD, observed.getEyePosition(), null, null);
            if (order != null && current == null) npc.becomeAlertFor(20);
        }

        if (observed == null) {
            supportingRetreat = false;
            return;
        }
        if (!npc.fireAtNearestTargetGoal.isHoldingGun()) {
            // Leave navigation and swinging to the regular melee goal between retreats.
            supportingRetreat = false;
            if (npc.distanceToSqr(observed) >= MELEE_RESET_DISTANCE_SQR) meleeRetreatUntil = 0;
            order = now < meleeRetreatUntil ? retreatFrom(observed) : null;
        } else if (squad.leader != npc) {
            double range = supportingRetreat ? FALL_BACK_DISTANCE_SQR : CLOSE_RETREAT_DISTANCE_SQR;
            supportingRetreat = npc.distanceToSqr(observed) < range;
            if (supportingRetreat) order = retreatFrom(observed);
        }
    }

    private static Order retreatFrom(LivingEntity observed) {
        return new Order(Action.FALL_BACK, observed.getEyePosition(), observed.blockPosition(), null);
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
                && PlayerCombatAlerts.inAlertRange(other.leader, npc) && other.eligible(npc)) {
                other.add(npc);
                return;
            }
        }
        squad = new Squad(npc, observed, now);
    }

    private void leave() {
        if (squad == null) return;
        if (squad.leader != npc) squad.support.remove(npc);
        else squad.support.clear();
        squad = null;
        meleeRetreatUntil = 0;
        nextMeleeAttack = 0;
        supportingRetreat = false;
    }

    private static final class Support {
        private Order current;
        private Order inTransit;
        private long arrivesAt;
        private BlockPos exit;
        private boolean primaryGuard;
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

        void advance(Order update, long now, long delay) {
            if (current != null) {
                current = update;
                inTransit = null;
            } else if (inTransit != null) {
                // An ally who hasn't heard the first report still has to wait for it.
                inTransit = update;
                receive(now);
            } else {
                send(update, now, delay);
            }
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
        private final long advanceAt;
        private BlockPos center;
        private TacticalArea.Exits exits;
        private boolean advancing;
        private boolean fallingBack;
        private Focus searchFocus;

        Squad(AutoGunOperator leader, LivingEntity observed, long now) {
            this.leader = leader;
            this.target = observed.getUUID();
            this.advanceAt = now + NpcBehaviorConfig.combatAwarenessFor(leader.getTemplateId()).tacticalMaxWaitTicks();
            see(observed, now);
        }

        boolean active(long now) {
            return leader.getTacticalCombat().squad == this && leader.isAlive() && !leader.isRemoved()
                && (searchFocus == null ? now - lastContact <= CONTACT_TIMEOUT : now < searchFocus.expiresAt());
        }

        void add(AutoGunOperator ally) {
            var tactics = ally.getTacticalCombat();
            if (tactics.squad != null) return;
            support.put(ally, new Support());
            tactics.squad = this;
        }

        void tickLeader(@Nullable LivingEntity observed, long now) {
            if (observed != null) {
                see(observed, now);
            } else if (now - lastContact >= LOST_SIGHT_SEARCH_TICKS) {
                if (searchFocus == null) {
                    var search = NpcBehaviorConfig.combatAwarenessFor(leader.getTemplateId()).search();
                    long expiresAt = now + SEARCH_APPROACH_TIMEOUT + search.durationTicks();
                    Focus lastSeen = leader.getPlayerAlert().lostVisualFocus(now);
                    // Use the exact saved position if it still belongs to this sighting.
                    searchFocus = lastSeen != null && lastSeen.observedAt() >= latest.tick()
                        ? new Focus(lastSeen.lookAt(), lastSeen.destination(), lastSeen.observedAt(), expiresAt)
                        : new Focus(latest.eyes(), latest.feet(), latest.tick(), expiresAt);
                    leader.becomeAlertFor(SEARCH_APPROACH_TIMEOUT + search.durationTicks());
                }
                // Keep the allies on their existing orders while the point searches.
                return;
            }
            boolean settled = now - areaSince >= SIGHTING_INTERVAL * 2;
            if (settled && now >= nextAreaScan && !advancing) {
                nextAreaScan = now + AREA_CHECK_INTERVAL;
                exits = TacticalArea.inspect((ServerLevel) leader.level(), center);
            }
            if (now < nextReport && (advancing || now < advanceAt)) return;
            nextReport = now + REPORT_INTERVAL;
            support.entrySet().removeIf(entry -> !eligible(entry.getKey())
                || (observed != null && !CompanionCombat.acquires(entry.getKey(), observed)));
            if (!advancing && observed != null) {
                for (AutoGunOperator ally : PlayerCombatAlerts.nearbyAllies(leader)) {
                    if (eligible(ally) && CompanionCombat.acquires(ally, observed)) add(ally);
                }
            }

            if (!advancing) {
                if (settled && exits != null) assignExits(now);
                if (now >= advanceAt || (settled && postsReady())) {
                    advancing = true;
                    Order push = advanceOrder();
                    support.forEach((ally, member) -> member.advance(push, now, PlayerCombatAlerts.delayTicks(leader, ally)));
                    return;
                }
            }

            int index = 0;
            for (var entry : support.entrySet()) {
                Order update = advancing ? advanceOrder() : supportOrder(entry.getValue(), index++, settled);
                entry.getValue().send(update, now, PlayerCombatAlerts.delayTicks(leader, entry.getKey()));
            }
        }

        private boolean eligible(AutoGunOperator ally) {
            LivingEntity current = ally.getTarget();
            var allySquad = ally.getTacticalCombat().squad;
            return ally.isAlive() && !ally.isRemoved() && !ally.isNoAi()
                && ally.level() == leader.level() && ally.isAlliedTo(leader) && !ally.isOpposedTo(leader)
                && (current == null || target.equals(current.getUUID()))
                && NpcBehaviorConfig.combatAwarenessFor(ally.getTemplateId()).combatAiType() == CombatAiType.TACTICAL_SEEKER
                && (allySquad == null || allySquad == this);
        }

        private void see(LivingEntity observed, long now) {
            boolean reacquired = now - lastContact > 1 || searchFocus != null;
            lastContact = now;
            searchFocus = null;
            if (!reacquired && latest != null && now - latest.tick() < SIGHTING_INTERVAL) return;
            previous = latest;
            latest = new Sighting(observed.position(), observed.getEyePosition(), now);
            if (center == null || latest.feet().distanceToSqr(Vec3.atBottomCenterOf(center)) > 16) {
                center = BlockPos.containing(latest.feet());
                areaSince = now;
                nextAreaScan = now;
                exits = null;
                support.values().forEach(member -> member.exit = null);
            }
        }

        private void assignExits(long now) {
            Map<BlockPos, Integer> occupants = new HashMap<>();
            var unassigned = new ArrayList<Map.Entry<AutoGunOperator, Support>>();
            for (var entry : support.entrySet()) {
                Support member = entry.getValue();
                // Keep the primary guard in place while distributing the extra members.
                if (member.primaryGuard && member.exit != null && exits.positions().contains(member.exit)
                    && occupants.putIfAbsent(member.exit, 1) == null) continue;
                member.primaryGuard = false;
                member.exit = null;
                unassigned.add(entry);
            }

            for (var entry : unassigned) {
                BlockPos exit = bestExit(entry, occupants, 0, now);
                if (exit != null) {
                    entry.getValue().exit = exit;
                    entry.getValue().primaryGuard = true;
                    occupants.put(exit, 1);
                }
            }

            int withLeader = 1;
            for (var entry : unassigned) {
                Support member = entry.getValue();
                if (member.exit != null) continue;
                BlockPos exit = bestExit(entry, occupants, withLeader - 1, now);
                if (exit == null) {
                    withLeader++;
                } else {
                    member.exit = exit;
                    occupants.merge(exit, 1, Integer::sum);
                }
            }
        }

        @Nullable
        private BlockPos bestExit(Map.Entry<AutoGunOperator, Support> entry, Map<BlockPos, Integer> occupants,
                                  int maxOccupants, long now) {
            BlockPos best = null;
            int lowestCount = maxOccupants;
            double bestDistance = Double.POSITIVE_INFINITY;
            for (BlockPos exit : exits.positions()) {
                int count = occupants.getOrDefault(exit, 0);
                if (count > lowestCount || (exit.equals(entry.getValue().blockedExit) && now < entry.getValue().retryExitAt)) continue;
                double distance = entry.getKey().distanceToSqr(Vec3.atBottomCenterOf(exit));
                if (count == lowestCount && distance >= bestDistance) continue;
                lowestCount = count;
                bestDistance = distance;
                best = exit;
            }
            return best;
        }

        private boolean postsReady() {
            if (exits == null || !exits.allKnownAndCoverable()) return false;
            if (exits.positions().isEmpty()) return true;
            var covered = new HashSet<BlockPos>();
            for (var entry : support.entrySet()) {
                Support member = entry.getValue();
                Order current = member.current;
                if (current == null) return false;
                boolean guarding = member.exit != null;
                if (guarding && (current.action() != Action.GUARD || !member.exit.equals(current.destination()))) return false;
                if (!guarding && current.action() != Action.RALLY) return false;
                if (entry.getKey().distanceToSqr(Vec3.atBottomCenterOf(current.destination())) > POST_DISTANCE_SQR) return false;
                if (guarding) covered.add(member.exit);
            }
            return covered.containsAll(exits.positions());
        }

        private Order supportOrder(Support member, int index, boolean settled) {
            if (settled && exits != null && !exits.positions().isEmpty()) {
                return member.exit == null ? rallyOrder() : new Order(Action.GUARD, latest.eyes(), member.exit, center);
            }
            if (index >= 2) return rallyOrder();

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

        private Order rallyOrder() {
            Vec3 away = leader.position().subtract(latest.feet()).multiply(1, 0, 1).normalize();
            BlockPos position = BlockPos.containing(leader.position().add(away.scale(2)));
            return new Order(Action.RALLY, latest.eyes(), position, null);
        }

        @Nullable
        Order leaderOrder(@Nullable LivingEntity observed) {
            if (observed == null) {
                fallingBack = false;
                if (searchFocus != null) return null;
                return advancing ? advanceOrder() : new Order(Action.HOLD, latest.eyes(), null, null);
            }
            if (!leader.fireAtNearestTargetGoal.isHoldingGun()) return null;

            double distance = leader.distanceToSqr(observed);
            double retreatAt = advancing ? CLOSE_RETREAT_DISTANCE_SQR : FALL_BACK_DISTANCE_SQR;
            double stopRetreatAt = advancing ? FALL_BACK_DISTANCE_SQR : PRESS_DISTANCE_SQR;
            if (fallingBack ? distance < stopRetreatAt : distance <= retreatAt) {
                fallingBack = true;
                return retreatFrom(observed);
            }
            fallingBack = false;
            if (advancing) return advanceOrder();
            if (distance > PRESS_DISTANCE_SQR) {
                return new Order(Action.PRESS, latest.eyes(), BlockPos.containing(latest.feet()), null);
            }
            return new Order(Action.HOLD, latest.eyes(), null, null);
        }

        private Order advanceOrder() {
            return new Order(Action.ADVANCE, latest.eyes(), BlockPos.containing(latest.feet()), null);
        }
    }
}
