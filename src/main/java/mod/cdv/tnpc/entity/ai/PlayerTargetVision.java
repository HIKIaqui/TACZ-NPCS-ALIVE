package mod.cdv.tnpc.entity.ai;

import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.data.NpcBehaviorConfig.CombatAiType;
import mod.cdv.tnpc.data.NpcBehaviorConfig.VisionSettings;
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
        return usesVisualTracking(candidate, NpcBehaviorConfig.combatAwarenessFor(observer.getTemplateId()).vision());
    }

    private static boolean usesVisualTracking(LivingEntity candidate, VisionSettings vision) {
        return candidate instanceof Player ? vision.players()
            : vision.followers() && candidate instanceof AutoGunOperator npc && Companions.active(npc);
    }

    public static boolean valid(AutoGunOperator observer, LivingEntity candidate) {
        return candidate.level() == observer.level() && candidate.isAlive() && !candidate.isSpectator();
    }

    /** One observer pose per target query; compute the head direction only if a tracked target is in range. */
    public static final class Scan {
        private final AutoGunOperator observer;
        private final VisionSettings vision;
        private final double x, y, z, rangeSqr;
        private Vec3 forward;

        public Scan(AutoGunOperator observer, VisionSettings vision, double range) {
            this.observer = observer;
            this.vision = vision;
            x = observer.getX();
            y = observer.getEyeY();
            z = observer.getZ();
            rangeSqr = range * range;
        }

        public boolean includesPlayer(Player player) {
            return includes(player, vision.players());
        }

        public boolean includesNonPlayer(LivingEntity candidate) {
            if (candidate instanceof Player) return false;
            return !usesVisualTracking(candidate, vision) || includes(candidate, true);
        }

        private boolean includes(LivingEntity candidate, boolean tracked) {
            if (!valid(observer, candidate)) return false;
            double dx = candidate.getX() - x;
            double dy = candidate.getEyeY() - y;
            double dz = candidate.getZ() - z;
            double distanceSqr = dx * dx + dy * dy + dz * dz;
            if (distanceSqr > rangeSqr) return false;
            if (!tracked || vision.coneDegrees() == 360) return true;
            if (forward == null) forward = Vec3.directionFromRotation(observer.getXRot(), observer.getYHeadRot());
            double dot = forward.x * dx + forward.y * dy + forward.z * dz;
            return dot >= vision.coneCosine() * Math.sqrt(distanceSqr);
        }
    }

    public static boolean isInRangeAndCone(AutoGunOperator observer, LivingEntity candidate, double range) {
        var vision = NpcBehaviorConfig.combatAwarenessFor(observer.getTemplateId()).vision();
        return new Scan(observer, vision, range).includes(candidate, usesVisualTracking(candidate, vision));
    }

    public static boolean canAcquire(AutoGunOperator npc, LivingEntity candidate) {
        if (candidate == npc.getTarget()) return true;
        var awareness = NpcBehaviorConfig.combatAwarenessFor(npc.getTemplateId());
        var vision = awareness.vision();
        if (usesVisualTracking(candidate, vision)) {
            return new Scan(npc, vision, npc.getDetectionRange()).includes(candidate, true)
                && npc.getSensing().hasLineOfSight(candidate);
        }
        return awareness.combatAiType() == CombatAiType.SEEKER
            || (valid(npc, candidate) && npc.getSensing().hasLineOfSight(candidate));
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
