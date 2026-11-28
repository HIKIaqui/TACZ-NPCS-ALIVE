package mod.cdv.tnpc.entity.goal;

import java.util.ArrayDeque;
import java.util.EnumSet;
import mod.cdv.tnpc.companion.CompanionCombat;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.DamageEscapeEvents;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Notice;
import mod.cdv.tnpc.entity.ai.PlayerTargetVision;
import mod.cdv.tnpc.reputation.NpcKillReputation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Handles one or two local melee attacks without assigning a combat target. */
public final class MinorRetaliationGoal extends Goal {
    private static final int LOCATE_TICKS = 100;
    private static final int RETALIATE_TICKS = 100;
    private static final int SWING_INTERVAL = 12;
    private static final int REPATH_INTERVAL = 10;

    private record Hit(Player attacker, Notice notice, Vec3 lookAt, int swings, boolean tolerated) {}

    private final AutoGunOperator npc;
    private final ArrayDeque<Hit> pending = new ArrayDeque<>();
    private Hit found;
    private Vec3 lastSeen;
    private long endsAt;
    private long nextSwing;
    private long nextPath;
    private int swings;

    public MinorRetaliationGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    public void remember(Player attacker, Notice notice, Vec3 lookAt, float damage) {
        pending.addLast(new Hit(attacker, notice, lookAt, damage <= 2.5F ? 1 : 2, npc.isAlliedTo(attacker)));
    }

    public void expireUnseenHits(long now) {
        while (!pending.isEmpty() && now - pending.getFirst().notice().observedAt() > LOCATE_TICKS) {
            Hit hit = pending.removeFirst();
            if (npc.getTarget() != hit.attacker()) {
                Player attacker = hit.attacker();
                DamageEscapeEvents.reactToPlayerDamage(npc, attacker, hit.notice());
                if (attacker.level() == npc.level() && attacker.isAlive()) {
                    if (!hit.tolerated()) npc.setLastHurtByMob(attacker);
                    if (attacker instanceof ServerPlayer player) {
                        NpcKillReputation.respondToPlayerHit(npc, player, hit.tolerated());
                        CompanionCombat.supportAttack(player, npc);
                    }
                }
            }
        }
    }

    public void cancel(Player attacker) {
        pending.removeIf(hit -> hit.attacker() == attacker);
        if (found != null && found.attacker() == attacker) finish();
    }

    @Override public boolean canUse() {
        return npc.isAlive() && npc.getTarget() == null && (found != null || !pending.isEmpty());
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (!canUse()) return;
        long now = npc.level().getGameTime();
        if (found == null) {
            Hit hit = pending.getFirst();
            if (now - hit.notice().observedAt() > LOCATE_TICKS) return;
            Player player = hit.attacker();
            if (!npc.canAttack(player) || !PlayerTargetVision.canAcquire(npc, player)) {
                npc.getLookControl().setLookAt(hit.lookAt());
                return;
            }

            found = pending.removeFirst();
            swings = found.swings();
            lastSeen = player.position();
            endsAt = now + RETALIATE_TICKS;
            nextSwing = now;
            nextPath = now;
        }

        Player player = found.attacker();
        if (now >= endsAt || player.level() != npc.level() || !player.isAlive() || !npc.canAttack(player)) {
            finish();
            return;
        }

        if (npc.getSensing().hasLineOfSight(player)) {
            lastSeen = player.position();
            npc.getLookControl().setLookAt(player, 30.0F, 90.0F);
            if (npc.isWithinMeleeAttackRange(player)) {
                npc.getNavigation().stop();
                if (now >= nextSwing) {
                    npc.performMinorRetaliation(player);
                    nextSwing = now + SWING_INTERVAL;
                    if (--swings == 0) finish();
                }
                return;
            }
        } else {
            npc.getLookControl().setLookAt(lastSeen.add(0, player.getEyeHeight(), 0));
        }

        if (now >= nextPath) {
            npc.getNavigation().moveTo(lastSeen.x, lastSeen.y, lastSeen.z, 1.0);
            nextPath = now + REPATH_INTERVAL;
        }
    }

    private void finish() {
        found = null;
        npc.getNavigation().stop();
    }

    @Override public void stop() {
        finish();
    }
}
