package mod.cdv.tnpc.entity.goal;

import java.util.EnumSet;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.TacticalArea;
import mod.cdv.tnpc.entity.ai.TacticalCombat.Action;
import mod.cdv.tnpc.entity.ai.TacticalCombat.Order;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

public final class TacticalMovementGoal extends Goal {
    private static final int REPATH_INTERVAL = 16;
    private final AutoGunOperator npc;
    private BlockPos destination;
    private Action action;
    private long nextPath;

    public TacticalMovementGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override public boolean canUse() { return npc.getTacticalCombat().order() != null; }
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void start() {
        nextPath = 0;
        npc.getNavigation().stop();
    }

    @Override
    public void tick() {
        Order order = npc.getTacticalCombat().order();
        if (order == null) return;
        Vec3 look = order.lookAt();
        npc.getLookControl().setLookAt(look.x, look.y, look.z, 30, 90);
        if (order.destination() == null) {
            npc.getNavigation().stop();
            destination = null;
            return;
        }

        long now = npc.level().getGameTime();
        if (action != order.action() || destination == null || destination.distSqr(order.destination()) > 4) {
            npc.getNavigation().stop();
            destination = order.destination();
            action = order.action();
        }

        if (npc.distanceToSqr(Vec3.atBottomCenterOf(order.destination())) <= 2.25) {
            npc.getNavigation().stop();
            return;
        }
        if (now < nextPath || !npc.getNavigation().isDone()) return;
        nextPath = now + REPATH_INTERVAL;

        Path path = findPath((ServerLevel) npc.level(), order);
        if (path != null && npc.getNavigation().moveTo(path, 1.2)) return;
        npc.getTacticalCombat().pathFailed(order, now);
    }

    private Path findPath(ServerLevel level, Order order) {
        BlockPos target = order.destination();
        int adjustment = order.action() == Action.GUARD ? 0 : 1;
        int pathsTried = 0;
        for (BlockPos candidate : BlockPos.withinManhattan(target, adjustment, 2, adjustment)) {
            if (TacticalArea.classify(level, candidate) != TacticalArea.Cell.WALKABLE) continue;
            Path route = npc.getNavigation().createPath(candidate, 0);
            if (route != null && route.canReach() && takesAlternateRoute(route, order)) return route;
            if (++pathsTried == 4) break;
        }
        return null;
    }

    private boolean takesAlternateRoute(Path path, Order order) {
        BlockPos center = order.avoidCenter();
        if (center == null) return true;
        int radius = order.action() == Action.GUARD ? TacticalArea.RADIUS - 1 : 2;
        if (inside(npc.blockPosition(), center, radius)) return true;
        for (int i = 0; i < path.getNodeCount(); i++) {
            if (inside(path.getNode(i).asBlockPos(), center, radius)) return false;
        }
        return true;
    }

    private static boolean inside(BlockPos pos, BlockPos center, int radius) {
        return Math.abs(pos.getX() - center.getX()) <= radius && Math.abs(pos.getZ() - center.getZ()) <= radius
            && Math.abs(pos.getY() - center.getY()) <= 2;
    }

    @Override
    public void stop() {
        npc.getNavigation().stop();
        destination = null;
        action = null;
    }
}
