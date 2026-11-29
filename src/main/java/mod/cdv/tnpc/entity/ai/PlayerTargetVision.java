package mod.cdv.tnpc.entity.ai;

import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;

/** Visual acquisition for players and NPCs assigned to a player as followers. */
@EventBusSubscriber(modid = "tacznpcs")
public final class PlayerTargetVision {
    private PlayerTargetVision() {}

    public static boolean usesVisualTracking(AutoGunOperator observer, LivingEntity candidate) {
        if (!(candidate instanceof Player) && !(candidate instanceof AutoGunOperator)) return false;
        var vision = NpcBehaviorConfig.combatAwarenessFor(observer.getTemplateId()).vision();
        return candidate instanceof Player ? vision.players()
            : vision.followers() && Companions.active((AutoGunOperator) candidate);
    }

    public static boolean valid(AutoGunOperator observer, LivingEntity candidate) {
        return candidate.level() == observer.level() && candidate.isAlive() && !candidate.isSpectator();
    }

    public static boolean isInRangeAndCone(AutoGunOperator observer, LivingEntity candidate, double range) {
        if (!valid(observer, candidate)) return false;

        Vec3 offset = candidate.getEyePosition().subtract(observer.getEyePosition());
        double distanceSqr = offset.lengthSqr();
        if (distanceSqr > range * range) return false;
        if (!usesVisualTracking(observer, candidate)) return true;

        var vision = NpcBehaviorConfig.combatAwarenessFor(observer.getTemplateId()).vision();
        if (vision.coneDegrees() == 360) return true;
        Vec3 forward = Vec3.directionFromRotation(observer.getXRot(), observer.getYHeadRot());
        return forward.dot(offset) >= vision.coneCosine() * Math.sqrt(distanceSqr);
    }

    public static boolean canAcquire(AutoGunOperator npc, LivingEntity candidate) {
        return candidate == npc.getTarget() || !usesVisualTracking(npc, candidate)
            || canSee(npc, candidate, npc.getDetectionRange());
    }

    public static boolean canSee(AutoGunOperator npc, LivingEntity candidate, double range) {
        return isInRangeAndCone(npc, candidate, range) && npc.getSensing().hasLineOfSight(candidate);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTargetChange(LivingChangeTargetEvent event) {
        // Check the candidate that NeoForge is about to assign, including redirected targets.
        LivingEntity candidate = event.getNewAboutToBeSetTarget();
        if (candidate != null && event.getEntity() instanceof AutoGunOperator npc
            && !npc.level().isClientSide
            && event.getTargetType() == LivingChangeTargetEvent.LivingTargetType.MOB_TARGET
            && !canAcquire(npc, candidate)) {
            event.setCanceled(true);
        }
    }
}
