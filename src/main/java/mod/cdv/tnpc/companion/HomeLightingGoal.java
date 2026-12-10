package mod.cdv.tnpc.companion;

import java.util.Comparator;
import java.util.EnumSet;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

public final class HomeLightingGoal extends Goal {
    private static final int RETRY_TICKS = 200;
    private static final int MAX_PATHS = 6;
    private static final int REACH_SQR = HomeSupplies.REACH * HomeSupplies.REACH;

    private final AutoGunOperator npc;
    private GlobalPos home;
    private HomeRoom.Bounds bounds;
    private BlockPos work;
    private boolean fetching;
    private boolean done;
    private Path path;
    private long nextCheck;
    private long timeout;

    public HomeLightingGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean available() {
        return CompanionHomes.atHome(npc) && CompanionHomes.lighting(npc)
            && npc.getTarget() == null && !npc.isOnAlert() && !npc.isOnFire() && !npc.isLeashed()
            && !npc.isPassenger() && !npc.isVehicle();
    }

    @Override public boolean canUse() {
        if (!available() || !(npc.level() instanceof ServerLevel level) || level.getGameTime() < nextCheck) return false;
        nextCheck = level.getGameTime() + RETRY_TICKS + npc.getRandom().nextInt(40);
        if (!EventHooks.canEntityGrief(level, npc)) return false;
        home = CompanionHomes.home(npc);
        if (home == null || level.dimension() != home.dimension()) return false;
        bounds = CompanionHomes.bounds(npc);
        if (!CompanionHomes.insideHome(level, bounds, npc.blockPosition())) return false;

        boolean carrying = CompanionHomes.carryingTorch(npc) && npc.getNpcInventory().hasInCargo(Items.TORCH);
        CompanionHomes.carryingTorch(npc, carrying);
        var room = CompanionHomes.inspect(level, npc.blockPosition());
        if (room == null) return false;

        fetching = !carrying;
        // Check that there is work before taking anything from a chest.
        return fetching
            ? room.floor().stream().anyMatch(pos -> bounds.contains(pos) && darkFloor(level, pos)) && planSupply(level, room)
            : planLight(level, room);
    }

    private boolean planSupply(ServerLevel level, HomeRoom.Room room) {
        int attempts = 0;
        int floorY = npc.blockPosition().getY();
        var chests = HomeSupplies.nearbyChests(level, bounds, floorY);
        chests.sort(Comparator.comparingDouble(pos -> npc.distanceToSqr(Vec3.atCenterOf(pos))));
        path = null;
        for (BlockPos pos : chests) {
            var chest = HomeSupplies.chest(level, pos);
            if (chest == null || HomeSupplies.torchSlot(chest) < 0) continue;
            if (reachable(pos)) {
                work = pos;
                return true;
            }
            for (BlockPos stand : BlockPos.withinManhattan(pos.atY(floorY), HomeSupplies.REACH, 0, HomeSupplies.REACH)) {
                if (attempts >= MAX_PATHS) break;
                if (!bounds.contains(stand) || !room.floor().contains(stand)) continue;
                Vec3 eye = Vec3.atBottomCenterOf(stand).add(0, npc.getEyeHeight(), 0);
                if (!reachableFrom(eye, pos)) continue;
                attempts++;
                path = pathTo(stand);
                if (path == null) continue;
                work = pos;
                return true;
            }
        }
        return false;
    }

    private boolean planLight(ServerLevel level, HomeRoom.Room room) {
        path = null;
        var candidates = room.floor().stream()
            .filter(pos -> bounds.contains(pos) && darkFloor(level, pos))
            .sorted(Comparator.comparingDouble(pos -> npc.distanceToSqr(Vec3.atCenterOf(pos))))
            .limit(MAX_PATHS).toList();
        for (BlockPos pos : candidates) {
            if (reachable(pos) || (path = pathTo(pos)) != null) {
                work = pos;
                return true;
            }
        }
        return false;
    }

    private Path pathTo(BlockPos pos) {
        Path path = npc.getNavigation().createPath(pos, 0);
        return path != null && path.canReach() ? path : null;
    }

    private static boolean darkFloor(ServerLevel level, BlockPos pos) {
        return HomeRoom.hasRoof(level, pos) && level.getBlockState(pos).isAir()
            && level.getBrightness(LightLayer.BLOCK, pos) < 8 && Blocks.TORCH.defaultBlockState().canSurvive(level, pos);
    }

    @Override public void start() {
        done = false;
        npc.endResting();
        timeout = npc.level().getGameTime() + 200;
        if (path != null) npc.getNavigation().moveTo(path, 1.0);
    }

    @Override public boolean canContinueToUse() {
        return !done && npc.level().getGameTime() < timeout && available()
            && home.equals(CompanionHomes.home(npc));
    }

    @Override public void tick() {
        Vec3 point = Vec3.atCenterOf(work);
        npc.getLookControl().setLookAt(point.x, point.y, point.z);
        if (reachable(work)) {
            var level = (ServerLevel)npc.level();
            if (CompanionHomes.insideHome(level, bounds, npc.blockPosition())
                && EventHooks.canEntityGrief(level, npc)) {
                if (fetching) fetchTorch(level);
                else placeTorch(level);
            }
            done = true;
        } else if (npc.getNavigation().isDone()) {
            done = true;
        }
    }

    private boolean reachable(BlockPos pos) {
        return reachableFrom(npc.getEyePosition(), pos);
    }

    private boolean reachableFrom(Vec3 eye, BlockPos pos) {
        Vec3 target = Vec3.atCenterOf(pos);
        if (eye.distanceToSqr(target) > REACH_SQR || !npc.level().hasChunkAt(pos)) return false;
        int sx = (int)Math.floor(eye.x) >> 4, sz = (int)Math.floor(eye.z) >> 4;
        int dx = pos.getX() >> 4, dz = pos.getZ() >> 4;
        var source = ((ServerLevel)npc.level()).getChunkSource();
        if (sx != dx && sz != dz && (source.getChunkNow(sx, dz) == null || source.getChunkNow(dx, sz) == null)) return false;
        var hit = npc.level().clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, npc));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    private void fetchTorch(ServerLevel level) {
        var chest = HomeSupplies.chest(level, work);
        if (chest == null) return;
        int slot = HomeSupplies.torchSlot(chest);
        if (slot < 0 || npc.getNpcInventory().insert(chest.getItem(slot).copyWithCount(1)) != 1) return;
        chest.removeItem(slot, 1);
        chest.setChanged();
        CompanionHomes.carryingTorch(npc, true);
        nextCheck = level.getGameTime() + 20;
    }

    private void placeTorch(ServerLevel level) {
        if (!darkFloor(level, work) || !npc.getNpcInventory().hasInCargo(Items.TORCH)) return;
        var old = level.getBlockState(work);
        var torch = Blocks.TORCH.defaultBlockState();
        int staged = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        if (!level.setBlock(work, torch, staged)) return;

        if (EventHooks.onBlockPlace(npc, BlockSnapshot.create(level.dimension(), level, work), Direction.UP)
            || !level.getBlockState(work).is(Blocks.TORCH)
            || !npc.getNpcInventory().consumeFromCargo(Items.TORCH)) {
            if (level.getBlockState(work).is(Blocks.TORCH)) level.setBlock(work, old, staged);
            return;
        }
        CompanionHomes.carryingTorch(npc, false);
        level.updateNeighborsAt(work, old.getBlock());
        old.updateIndirectNeighbourShapes(level, work, Block.UPDATE_ALL);
        torch.updateNeighbourShapes(level, work, Block.UPDATE_ALL);
        torch.updateIndirectNeighbourShapes(level, work, Block.UPDATE_ALL);
        npc.swing(InteractionHand.MAIN_HAND);
    }

    @Override public void stop() {
        npc.getNavigation().stop();
        path = null;
    }
}
