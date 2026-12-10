package mod.cdv.tnpc.companion;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The floor mask is transient. Only the anchor and horizontal bounds are saved. */
final class HomeRoom {
    record Bounds(int minX, int maxX, int minZ, int maxZ) {
        boolean contains(BlockPos pos) { return contains(pos, 0); }

        boolean contains(BlockPos pos, int margin) {
            return pos.getX() >= minX - margin && pos.getX() <= maxX + margin
                && pos.getZ() >= minZ - margin && pos.getZ() <= maxZ + margin;
        }
    }

    record Room(BlockPos anchor, Bounds bounds, Set<BlockPos> floor) {}

    private HomeRoom() {}

    @Nullable static Room inspect(ServerLevel level, BlockPos start, int minimum, int maximum) {
        if (!level.hasChunkAt(start) || !interior(level, start)) return null;
        int span = (int)Math.ceil(2 * Math.sqrt(maximum));
        Set<BlockPos> floor = new LinkedHashSet<>();
        var scan = new ArrayDeque<BlockPos>();
        Set<BlockPos> boundary = new HashSet<>();
        floor.add(start.immutable());
        scan.add(start.immutable());
        int minX = start.getX(), maxX = minX, minZ = start.getZ(), maxZ = minZ;
        int wallCells = 0, gaps = 0;

        while (!scan.isEmpty()) {
            BlockPos pos = scan.removeFirst();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos next = pos.relative(side);
                if (floor.contains(next) || boundary.contains(next)) continue;
                if (!level.hasChunkAt(next) || !level.getWorldBorder().isWithinBounds(next)) return null;
                if (!interior(level, next)) {
                    boundary.add(next);
                    wallCells += 2;
                    if (!barrier(level, next)) gaps++;
                    if (!barrier(level, next.above())) gaps++;
                    continue;
                }
                minX = Math.min(minX, next.getX());
                minZ = Math.min(minZ, next.getZ());
                maxX = Math.max(maxX, next.getX());
                maxZ = Math.max(maxZ, next.getZ());
                if (floor.size() == maximum || maxX - minX + 1 > span || maxZ - minZ + 1 > span) return null;
                floor.add(next);
                scan.add(next);
            }
        }

        if (floor.size() < minimum || gaps * 4L > wallCells) return null;
        var center = new Vec3((minX + (double)maxX + 1) / 2, start.getY(), (minZ + (double)maxZ + 1) / 2);
        BlockPos anchor = floor.stream().min(Comparator.comparingDouble(pos -> Vec3.atBottomCenterOf(pos).distanceToSqr(center))).orElseThrow();
        return new Room(anchor, new Bounds(minX, maxX, minZ, maxZ), Set.copyOf(floor));
    }

    static boolean hasRoof(ServerLevel level, BlockPos feet) {
        return level.hasChunkAt(feet)
            && level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ()) > feet.getY() + 1;
    }

    private static boolean interior(ServerLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())) return false;
        return !barrier(level, pos) && !barrier(level, pos.above())
            && level.getFluidState(pos).isEmpty() && level.getFluidState(pos.above()).isEmpty()
            && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
            && hasRoof(level, pos);
    }

    private static boolean barrier(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof DoorBlock || !state.getCollisionShape(level, pos).isEmpty();
    }
}
