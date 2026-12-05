package mod.cdv.tnpc.entity.goal;

import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;

/** Preserves the original nearby-enemy alert without owning or clearing our target. */
public class AlertEnemiesGoal extends Goal {
    private final AutoGunOperator op;
    private final TargetingConditions conditions = TargetingConditions.forCombat().range(24.0);
    private long nextScanTick;

    public AlertEnemiesGoal(AutoGunOperator op) {
        this.op = op;
        // No MOVE, LOOK or TARGET locks: this is a throttled notification task.
    }

    @Override
    public boolean canUse() {
        return this.op.getTemplate() != null && (!mod.cdv.tnpc.companion.Companions.active(op) || (!mod.cdv.tnpc.companion.CompanionCombat.defensive(op) && !mod.cdv.tnpc.dialogue.NpcConversations.holdingCompanionCombat(op) && !mod.cdv.tnpc.companion.CompanionCombat.catchingUp(op)));
    }

    @Override
    public boolean canContinueToUse() {
        return this.canUse();
    }

    @Override
    public void tick() {
        long now = this.op.level().getGameTime();
        if (now < this.nextScanTick) return;
        this.nextScanTick = now + 20;
        // This notification must not bypass our reduced perception while calm/resting.
        double scanRange = Math.min(24.0, this.op.getDetectionRange());
        this.conditions.range(scanRange);
        // Only our NPCs can receive this notification. Check their ability to
        // retaliate before asking vanilla to check visibility.
        var area = this.op.getBoundingBox().inflate(scanRange, Math.min(8.0, scanRange), scanRange);
        var recipients = this.op.level().getEntitiesOfClass(AutoGunOperator.class, area,
            enemy -> enemy != this.op && enemy.isAlive() && enemy.getTarget() == null);
        recipients.removeIf(enemy -> {
            double range = Math.min(enemy.getAttributeValue(Attributes.FOLLOW_RANGE), enemy.getDetectionRange());
            return !(this.op.distanceToSqr(enemy) < range * range)
                || !enemy.isOpposedTo(this.op) || !enemy.canAttack(this.op) || !this.conditions.test(this.op, enemy);
        });
        for (AutoGunOperator enemy : recipients) {
            if (enemy.getTarget() == null) enemy.setTarget(this.op);
        }
    }
}
