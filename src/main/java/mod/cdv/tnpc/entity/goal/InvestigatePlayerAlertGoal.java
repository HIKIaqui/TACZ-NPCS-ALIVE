package mod.cdv.tnpc.entity.goal;

import java.util.EnumSet;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.data.NpcBehaviorConfig.SearchSettings;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Focus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Looks toward damage reports and searches around the last visible position. */
public final class InvestigatePlayerAlertGoal extends Goal {
    private final AutoGunOperator npc;
    private Focus activeFocus;
    private Focus finishedFocus;
    private long searchEndsAt;
    private long sweepStartedAt;
    private float sweepHeading;
    private boolean roaming;

    public InvestigatePlayerAlertGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Nullable
    private Focus focus() {
        if (!npc.isAlive() || npc.getTarget() != null) return null;

        long now = npc.level().getGameTime();
        Focus current = npc.getPlayerAlert().focus(now);
        // Even a loadout with a short alert timeout gets the full local search after arrival.
        if (current == null && now < searchEndsAt) current = activeFocus;
        return current == finishedFocus ? null : current;
    }

    @Override public boolean canUse() { return focus() != null; }
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void tick() {
        Focus current = focus();
        if (current == null) return;

        var search = NpcBehaviorConfig.combatAwarenessFor(npc.getTemplateId()).search();
        Vec3 anchor = current.destination();
        if (current != activeFocus) {
            npc.getNavigation().stop();
            activeFocus = current;
            searchEndsAt = 0;
            roaming = false;
            if (anchor != null && !npc.blockPosition().equals(BlockPos.containing(anchor))
                && npc.level().hasChunkAt(BlockPos.containing(anchor))) {
                npc.getNavigation().moveTo(anchor.x, anchor.y, anchor.z, search.speed());
            }
        }

        if (anchor == null) {
            lookAt(current.lookAt());
            return;
        }

        long now = npc.level().getGameTime();
        if (searchEndsAt == 0) {
            if (!npc.getNavigation().isDone()) {
                lookAt(current.lookAt());
                return;
            }
            searchEndsAt = now + search.durationTicks();
            npc.becomeAlertFor(search.durationTicks());
            startSweep(now);
        }

        if (now >= searchEndsAt) {
            finishedFocus = current;
            npc.getNavigation().stop();
            return;
        }

        if (roaming) {
            Path path = npc.getNavigation().getPath();
            if (path != null && !path.isDone()) {
                Vec3 next = Vec3.atBottomCenterOf(path.getNextNodePos());
                lookAt(new Vec3(next.x, npc.getEyeY(), next.z));
                return;
            }
            startSweep(now);
        }

        long sweptTicks = now - sweepStartedAt;
        if (sweptTicks >= (long) search.lookTicksPerDirection() * 4) {
            if (tryRoam(anchor, search)) {
                roaming = true;
                return;
            }
            startSweep(now);
            sweptTicks = 0;
        }

        float yaw = sweepHeading + 90.0F * (sweptTicks / search.lookTicksPerDirection());
        Vec3 direction = Vec3.directionFromRotation(0.0F, yaw);
        lookAt(npc.getEyePosition().add(direction.scale(4.0)));
    }

    private void startSweep(long now) {
        roaming = false;
        sweepStartedAt = now;
        sweepHeading = npc.getYHeadRot();
    }

    private boolean tryRoam(Vec3 anchor, SearchSettings search) {
        int radius = search.radius();
        if (radius == 0 || !withinSearchRadius(anchor, npc.position(), radius)) return false;
        double minimumStepSqr = Math.min(4.0, radius * radius);

        Vec3 destination = LandRandomPos.getPos(npc, radius, 2, position -> {
            Vec3 candidate = Vec3.atBottomCenterOf(position);
            double stepSqr = candidate.distanceToSqr(npc.position());
            return npc.level().hasChunkAt(position) && withinSearchRadius(anchor, candidate, radius) && stepSqr >= minimumStepSqr
                ? -Math.abs(stepSqr - 16) : Double.NEGATIVE_INFINITY;
        });
        if (destination == null) return false;

        Path path = npc.getNavigation().createPath(BlockPos.containing(destination), 0);
        if (path == null || !path.canReach()) return false;
        for (int i = 0; i < path.getNodeCount(); i++) {
            if (!withinSearchRadius(anchor, Vec3.atBottomCenterOf(path.getNode(i).asBlockPos()), radius)) return false;
        }
        return npc.getNavigation().moveTo(path, search.speed());
    }

    private static boolean withinSearchRadius(Vec3 anchor, Vec3 position, int radius) {
        return anchor.distanceToSqr(position) <= radius * radius;
    }

    private void lookAt(Vec3 point) {
        npc.getLookControl().setLookAt(point.x, point.y, point.z, 30.0F, 90.0F);
    }

    @Override
    public void stop() {
        npc.getNavigation().stop();
        activeFocus = null;
        searchEndsAt = 0;
        roaming = false;
    }
}
