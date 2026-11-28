package mod.cdv.tnpc.entity.goal;

import java.util.ArrayList;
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
        // Keep the vanilla search area for mobs. The player cone can see above and below it.
        var candidates = new ArrayList<>(npc.level().getEntitiesOfClass(
            LivingEntity.class, getTargetSearchArea(range), entity -> !(entity instanceof Player)));
        var memory = npc.getPlayerAlert();
        var clue = npc.getTemplate() != null ? memory.unidentifiedAggression(npc.level().getGameTime()) : null;
        ServerPlayer suspect = null;
        double closest = Double.POSITIVE_INFINITY;
        for (Player player : npc.level().players()) {
            if (!PlayerTargetVision.isInRangeAndCone(npc, player, range)) continue;
            candidates.add(player);
            if (clue == null || !(player instanceof ServerPlayer serverPlayer) || serverPlayer.isCreative()) continue;

            double distance = player.distanceToSqr(clue.lookAt());
            if (distance <= FactionExposure.IDENTIFICATION_RADIUS_SQR && distance < closest
                && npc.getSensing().hasLineOfSight(player)) {
                suspect = serverPlayer;
                closest = distance;
            }
        }
        if (suspect != null) {
            FactionExposure.identify(suspect, clue.assaultedFaction(), clue.observedAt());
            memory.identified(clue);
        }
        target = npc.level().getNearestEntity(
            candidates, targetConditions, npc, npc.getX(), npc.getEyeY(), npc.getZ());
    }
}
