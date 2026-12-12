package mod.cdv.tnpc.travel;

import java.util.EnumSet;
import mod.cdv.tnpc.companion.CompanionHomes;
import mod.cdv.tnpc.companion.CompanionExpeditions;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

public final class WalkToTravelDestinationGoal extends Goal {
    private final AutoGunOperator npc;
    private BlockPos target;
    private long nextPath;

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

    @Override public void start() { nextPath = 0; }

    @Override public void tick() {
        var expedition = CompanionExpeditions.waypoint(npc);
        if (expedition != null && npc.level() instanceof ServerLevel level && CompanionHomes.reached(npc, expedition)) {
            CompanionExpeditions.depart(npc, level, false);
            return;
        }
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
        boolean homeOrder = CompanionHomes.onHomeOrder(npc);
        if (homeOrder && tryHomePath(destination)) return;
        if (!homeOrder && offset.horizontalDistanceSqr() <= 16 * 16 && npc.level().hasChunkAt(target)
            && npc.getNavigation().moveTo(destination.x, destination.y, destination.z, 1)) return;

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
            if (npc.getNavigation().moveTo(step.x, step.y, step.z, 1)) return;
        }

        // When directly above or below a home, reaching an entrance can require
        // moving sideways or uphill first. Let the NPC search from another spot.
        if (homeOrder && Math.abs(offset.y) > 1 && offset.horizontalDistanceSqr() <= 16 * 16) {
            Vec3 scout = LandRandomPos.getPos(npc, 12, 6);
            if (scout != null && npc.level().hasChunkAt(BlockPos.containing(scout))) {
                var path = npc.getNavigation().createPath(BlockPos.containing(scout), 0);
                if (path != null && path.canReach()) npc.getNavigation().moveTo(path, 1);
            }
        }
    }

    private boolean tryHomePath(Vec3 destination) {
        double range = npc.getAttributeValue(Attributes.FOLLOW_RANGE);
        if (npc.distanceToSqr(destination) > range * range || !npc.level().hasChunkAt(target)) return false;

        var navigation = npc.getNavigation();
        // A route into a cave may visit many surface nodes before finding its entrance.
        navigation.setMaxVisitedNodesMultiplier(3.0f);
        Path path;
        try {
            path = navigation.createPath(target, 0);
        } finally {
            navigation.resetMaxVisitedNodesMultiplier();
        }
        return path != null && path.canReach() && navigation.moveTo(path, 1);
    }

    @Override public void stop() {
        npc.getNavigation().stop();
    }
}
