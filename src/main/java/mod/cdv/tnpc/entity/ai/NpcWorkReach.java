package mod.cdv.tnpc.entity.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Predicate;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public final class NpcWorkReach {
    private static final double REACH_SQUARED = 9;

    public record Route(@Nullable Path path) {}

    private NpcWorkReach() {}

    @Nullable public static Route route(AutoGunOperator npc, ServerLevel level, BlockPos target, int stepsBelowTarget) {
        return route(npc, level, target, stepsBelowTarget, box -> true);
    }

    @Nullable public static Route route(AutoGunOperator npc, ServerLevel level, BlockPos target, int stepsBelowTarget,
                                       Predicate<AABB> canStand) {
        if (canStand.test(npc.getBoundingBox()) && inReach(npc, level, npc.getEyePosition(), target)) return new Route(null);
        var stands = new ArrayList<BlockPos>();
        for (BlockPos pos : BlockPos.betweenClosed(target.offset(-2, -stepsBelowTarget, -2), target.offset(2, 1, 2))) {
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()) continue;
            var feet = Vec3.atBottomCenterOf(pos);
            var eye = feet.add(0, npc.getEyeHeight(), 0);
            if (inReach(npc, level, eye, target) && canStand.test(npc.getBoundingBox().move(feet.subtract(npc.position())))
                && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()) stands.add(pos.immutable());
        }
        stands.sort(Comparator.comparingDouble(pos -> pos.distSqr(npc.blockPosition())));
        for (var stand : stands.stream().limit(8).toList()) {
            var path = npc.getNavigation().createPath(stand, 0);
            if (path != null && path.canReach()) return new Route(path);
        }
        return null;
    }

    public static boolean inReach(AutoGunOperator npc, ServerLevel level, Vec3 eye, BlockPos target) {
        var center = Vec3.atCenterOf(target);
        if (eye.distanceToSqr(center) > REACH_SQUARED || !level.hasChunkAt(target) || !level.getWorldBorder().isWithinBounds(target))
            return false;
        var source = BlockPos.containing(eye);
        if (!level.hasChunkAt(source) || !level.hasChunkAt(new BlockPos(source.getX(), target.getY(), target.getZ()))
            || !level.hasChunkAt(new BlockPos(target.getX(), target.getY(), source.getZ()))) return false;
        var hit = level.clip(new ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, npc));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(target);
    }
}
