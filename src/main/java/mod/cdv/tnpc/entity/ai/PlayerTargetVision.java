package mod.cdv.tnpc.entity.ai;

import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;

/** Visual checks for acquiring a player target. */
@EventBusSubscriber(modid = "tacznpcs")
public final class PlayerTargetVision {
    private static final double COS_HALF_ANGLE = 0.5; // cos(60°), a 120° cone.

    private PlayerTargetVision() {}

    public static boolean isInRangeAndCone(AutoGunOperator npc, Player player, double range) {
        if (player.level() != npc.level() || !player.isAlive() || player.isSpectator()) return false;

        Vec3 offset = player.getEyePosition().subtract(npc.getEyePosition());
        double distanceSqr = offset.lengthSqr();
        if (distanceSqr > range * range) return false;
        Vec3 forward = Vec3.directionFromRotation(npc.getXRot(), npc.getYHeadRot());
        return forward.dot(offset) >= COS_HALF_ANGLE * Math.sqrt(distanceSqr);
    }

    public static boolean canAcquire(AutoGunOperator npc, LivingEntity candidate) {
        if (!(candidate instanceof Player player) || candidate == npc.getTarget()) return true;
        return isInRangeAndCone(npc, player, npc.getDetectionRange()) && npc.getSensing().hasLineOfSight(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTargetChange(LivingChangeTargetEvent event) {
        // Check the candidate that NeoForge is about to assign, including redirected targets.
        if (event.getNewAboutToBeSetTarget() instanceof Player player
            && event.getEntity() instanceof AutoGunOperator npc
            && !npc.level().isClientSide
            && event.getTargetType() == LivingChangeTargetEvent.LivingTargetType.MOB_TARGET
            && !canAcquire(npc, player)) {
            event.setCanceled(true);
        }
    }
}
