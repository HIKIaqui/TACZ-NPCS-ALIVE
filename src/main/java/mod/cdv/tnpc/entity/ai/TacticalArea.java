package mod.cdv.tnpc.entity.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

public final class TacticalArea {
    public static final int RADIUS = 5;
    private static final int MAX_EXITS_WIDTH = 4;
    private static final int[] NEIGHBOR_HEIGHTS = {0, 1, -1};
    private static final net.minecraft.world.phys.shapes.VoxelShape FOOTPRINT =
        Shapes.create(new AABB(0.18, 0, 0.18, 0.82, 1, 0.82));
    public enum Cell { WALKABLE, BLOCKED, UNKNOWN }
    public record Exits(List<BlockPos> positions, boolean allKnownAndCoverable) {}

    private TacticalArea() {}

    public static Exits inspect(ServerLevel level, BlockPos center) {
        return inspect(center, pos -> classify(level, pos));
    }

    public static Exits inspect(BlockPos center, Function<BlockPos, Cell> terrain) {
        Cell start = terrain.apply(center);
        if (start != Cell.WALKABLE) return new Exits(List.of(), false);
        var sample = new TerrainSample(center, terrain, start);
        var perimeter = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(center);
        boolean complete = true;
        while (!queue.isEmpty()) {
            BlockPos current = queue.removeFirst();
            if (horizontalDistance(current, center) == RADIUS) perimeter.add(current);
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                int x = current.getX() + direction.getStepX();
                int z = current.getZ() + direction.getStepZ();
                if (Math.abs(x - center.getX()) > RADIUS || Math.abs(z - center.getZ()) > RADIUS) continue;
                for (int dy : NEIGHBOR_HEIGHTS) {
                    int y = current.getY() + dy;
                    int index = sample.index(x, y, z);
                    Cell cell = sample.cell(index, x, y, z);
                    if (Math.abs(y - center.getY()) > TerrainSample.VERTICAL_RADIUS) {
                        // A traversable staircase leading beyond the sampled floors is an open escape.
                        if (cell != Cell.BLOCKED) complete = false;
                        continue;
                    }
                    if (cell == Cell.UNKNOWN) complete = false;
                    if (cell == Cell.WALKABLE) {
                        if (sample.visit(index)) queue.addLast(new BlockPos(x, y, z));
                        break;
                    }
                }
            }
        }

        if (perimeter.isEmpty()) return new Exits(List.of(), complete);
        List<BlockPos> exits = new ArrayList<>();
        for (BlockPos at : perimeter.stream().sorted(Comparator.comparingLong(BlockPos::asLong)).toList()) {
            if (!perimeter.remove(at)) continue;
            List<BlockPos> exit = takeOpening(at, perimeter);
            if (exit.size() > MAX_EXITS_WIDTH) {
                complete = false;
            } else {
                double x = exit.stream().mapToInt(BlockPos::getX).average().orElseThrow();
                double z = exit.stream().mapToInt(BlockPos::getZ).average().orElseThrow();
                exits.add(exit.stream().min(Comparator.comparingDouble(pos ->
                    (pos.getX() - x) * (pos.getX() - x) + (pos.getZ() - z) * (pos.getZ() - z))).orElseThrow());
            }
        }
        return new Exits(List.copyOf(exits), complete);
    }

    private static final class TerrainSample {
        private static final int WIDTH = RADIUS * 2 + 1;
        private static final int VERTICAL_RADIUS = 2;
        // Reserve one additional floor on each side for the boundary escape checks.
        private static final int HEIGHT = (VERTICAL_RADIUS + 1) * 2 + 1;
        private static final int VISITED = 4;
        private static final int CELL_MASK = 3;
        private static final Cell[] CELL_VALUES = Cell.values();
        // A zero cell has not been classified. The visited bit marks walkable cells queued for the flood fill.
        private final byte[] cells = new byte[WIDTH * WIDTH * HEIGHT];
        private final BlockPos center;
        private final Function<BlockPos, Cell> terrain;

        TerrainSample(BlockPos center, Function<BlockPos, Cell> terrain, Cell start) {
            this.center = center;
            this.terrain = terrain;
            int index = index(center.getX(), center.getY(), center.getZ());
            cells[index] = (byte) ((start.ordinal() + 1) | VISITED);
        }

        int index(int x, int y, int z) {
            return ((y - center.getY() + VERTICAL_RADIUS + 1) * WIDTH + x - center.getX() + RADIUS) * WIDTH
                + z - center.getZ() + RADIUS;
        }

        Cell cell(int index, int x, int y, int z) {
            int cached = cells[index] & CELL_MASK;
            if (cached != 0) return CELL_VALUES[cached - 1];
            Cell cell = terrain.apply(new BlockPos(x, y, z));
            if (cell != null) cells[index] = (byte) (cell.ordinal() + 1);
            return cell;
        }

        boolean visit(int index) {
            if ((cells[index] & VISITED) != 0) return false;
            cells[index] |= VISITED;
            return true;
        }
    }

    private static List<BlockPos> takeOpening(BlockPos start, Set<BlockPos> perimeter) {
        List<BlockPos> opening = new ArrayList<>();
        opening.add(start);
        for (int i = 0; i < opening.size(); i++) {
            BlockPos pos = opening.get(i);
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos next = pos.relative(direction).offset(0, dy, 0);
                    if (perimeter.remove(next)) opening.add(next);
                }
            }
        }
        return opening;
    }

    private static int horizontalDistance(BlockPos a, BlockPos b) {
        return Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ()));
    }

    public static Cell classify(ServerLevel level, BlockPos feet) {
        if (level.isOutsideBuildHeight(feet) || !level.getWorldBorder().isWithinBounds(feet)) return Cell.BLOCKED;
        if (!level.hasChunkAt(feet)) return Cell.UNKNOWN;
        BlockPos floor = feet.below();
        if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return Cell.BLOCKED;
        for (BlockPos block : List.of(feet, feet.above())) {
            var state = level.getBlockState(block);
            if (!state.getFluidState().isEmpty()) return Cell.BLOCKED;
            // A door is a possible player exit even while shut. The actual navigation still has to succeed.
            if (!(state.getBlock() instanceof DoorBlock) && Shapes.joinIsNotEmpty(
                state.getCollisionShape(level, block), FOOTPRINT, BooleanOp.AND)) return Cell.BLOCKED;
        }
        return Cell.WALKABLE;
    }

    public static Vec3 predict(Vec3 previous, Vec3 latest, long elapsed) {
        Vec3 direction = latest.subtract(previous).multiply(1, 0, 1);
        if (elapsed <= 0 || direction.lengthSqr() < 0.36) return latest;
        double distance = Math.min(6.0, direction.length() * 14.0 / elapsed);
        return latest.add(direction.normalize().scale(distance));
    }
}
