package mod.cdv.tnpc.travel;

import java.util.EnumSet;
import mod.cdv.tnpc.companion.CompanionHomes;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;

public final class WalkToTravelDestinationGoal extends Goal {
    private final AutoGunOperator npc;
    private BlockPos target;
    private long nextPath;
    private boolean openedDoors;

    public WalkToTravelDestinationGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level)) return false;
        var destination = NpcTravel.walkingDestination(npc, level);
        if (destination == null) return false;
        target = destination.pos();
        return true;
    }

    @Override public void start() {
        nextPath = 0;
        if (CompanionHomes.onHomeOrder(npc) && npc.getNavigation() instanceof GroundPathNavigation navigation
            && !navigation.getNodeEvaluator().canOpenDoors()) {
            navigation.setCanOpenDoors(true);
            openedDoors = true;
        }
    }

    @Override public void tick() {
        var home = CompanionHomes.returnDestination(npc);
        if (home != null && home.dimension() == npc.level().dimension() && CompanionHomes.reached(npc, home)) {
            CompanionHomes.finishArrival(npc);
            npc.getNavigation().stop();
            return;
        }

        long now = npc.level().getGameTime();
        if (now < nextPath || !npc.getNavigation().isDone()) return;
        nextPath = now + 20;

        Vec3 destination = Vec3.atBottomCenterOf(target);
        Vec3 offset = destination.subtract(npc.position());
        if (offset.horizontalDistanceSqr() <= 16 * 16 && npc.level().hasChunkAt(target)) {
            if (!CompanionHomes.onHomeOrder(npc)) {
                if (npc.getNavigation().moveTo(destination.x, destination.y, destination.z, 1)) return;
            } else {
                var path = npc.getNavigation().createPath(target, 0);
                if (path != null && path.canReach() && npc.getNavigation().moveTo(path, 1)) return;
            }
        }

        if (offset.horizontalDistanceSqr() > 12 * 12) {
            double fraction = 12 / offset.horizontalDistance();
            BlockPos waypoint = BlockPos.containing(npc.position().add(offset.x * fraction, 0, offset.z * fraction));
            if (npc.level().hasChunkAt(waypoint)) {
                var path = npc.getNavigation().createPath(waypoint, 1);
                if (path != null && path.canReach() && npc.getNavigation().moveTo(path, 1)) return;
            }
        }
        Vec3 step = LandRandomPos.getPosTowards(npc, 12, 5, destination);
        if (step != null && npc.level().hasChunkAt(BlockPos.containing(step))
            && step.distanceToSqr(destination) < npc.distanceToSqr(destination)) {
            npc.getNavigation().moveTo(step.x, step.y, step.z, 1);
        }
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        if (openedDoors && npc.getNavigation() instanceof GroundPathNavigation navigation) {
            navigation.setCanOpenDoors(false);
        }
        openedDoors = false;
    }
}
