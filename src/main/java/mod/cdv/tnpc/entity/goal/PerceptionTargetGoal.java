package mod.cdv.tnpc.entity.goal;

import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.PlayerTargetVision;
import mod.cdv.tnpc.reputation.FactionExposure;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.player.Player;

/** Awareness limits acquisition; vanilla FOLLOW_RANGE and unseen memory still govern pursuit. */
public final class PerceptionTargetGoal extends NearestAttackableTargetGoal<LivingEntity> {
    private final AutoGunOperator npc;
    public PerceptionTargetGoal(AutoGunOperator npc) {
        super(npc, LivingEntity.class, true, target -> npc.getTemplate() != null && mod.cdv.tnpc.companion.CompanionCombat.acquires(npc,target));
        this.npc = npc;
    }
    @Override public boolean canContinueToUse() {
        return npc.getTarget() != null && mod.cdv.tnpc.companion.CompanionCombat.acquires(npc,npc.getTarget()) && super.canContinueToUse();
    }
    @Override protected void findTarget() {
        double range = npc.getDetectionRange();
        targetConditions.range(range);
        var vision = NpcBehaviorConfig.combatAwarenessFor(npc.getTemplateId()).vision();
        var scan = new PlayerTargetVision.Scan(npc, vision, range);
        // EntityGetter returns a fresh list. Players can be seen above and below the mob search area.
        var candidates = npc.level().getEntitiesOfClass(LivingEntity.class, getTargetSearchArea(range), scan::includesNonPlayer);
        var memory = npc.getPlayerAlert();
        var clue = npc.getTemplate() != null ? memory.unidentifiedAggression(npc.level().getGameTime()) : null;
        double suspicionRadiusSqr = vision.suspicionRadiusSqr();
        ServerPlayer suspect = null;
        double closest = Double.POSITIVE_INFINITY;
        for (Player player : npc.level().players()) {
            if (!scan.includesPlayer(player)) continue;
            candidates.add(player);
            if (clue == null || !(player instanceof ServerPlayer serverPlayer) || serverPlayer.isCreative()) continue;

            double distance = player.distanceToSqr(clue.lookAt());
            if (distance <= suspicionRadiusSqr && distance < closest
                && npc.getSensing().hasLineOfSight(player)) {
                suspect = serverPlayer;
                closest = distance;
            }
        }
        if (suspect != null) {
            FactionExposure.identify(suspect, clue.assaultedFaction(), clue.observedAt());
            memory.identified(clue);
        }
        // Vanilla tests visibility before comparing distance. A farther candidate
        // cannot replace a valid closer target, so defer the combat/visibility test.
        double x = npc.getX(), y = npc.getEyeY(), z = npc.getZ();
        double bestDistance = -1.0;
        target = null;
        for (LivingEntity candidate : candidates) {
            double distance = candidate.distanceToSqr(x, y, z);
            if ((bestDistance == -1.0 || distance < bestDistance) && targetConditions.test(npc, candidate)) {
                bestDistance = distance;
                target = candidate;
            }
        }
    }
}
