package mod.cdv.tnpc.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

public final class HomeFarmingGoal extends Goal {
    private static final int TIMEOUT = 240;
    private static final int RETRY = 60;
    private static final double REACH_SQUARED = 9;

    record Route(@Nullable Path path) {}
    private record Job(BlockPos target, Route route, @Nullable ItemStack delivery) {}

    private final AutoGunOperator npc;
    private HomeFarms.Farm farm;
    @Nullable private Job job;
    private long nextCheck;
    private long deadline;
    private boolean working;

    public HomeFarmingGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    public boolean working() { return working; }

    private boolean available() {
        return CompanionHomes.atHome(npc) && HomeFarms.enabled(npc) && npc.getTarget() == null
            && !npc.isOnAlert() && !npc.isOnFire() && !npc.isLeashed() && !npc.isPassenger() && !npc.isVehicle()
            && NpcConversations.partner(npc) == null;
    }

    @Override public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level) || level.getGameTime() < nextCheck || !available()) return false;
        nextCheck = level.getGameTime() + RETRY + npc.getRandom().nextInt(20);
        if (!EventHooks.canEntityGrief(level, npc)) return false;
        farm = HomeFarms.assigned(npc);
        if (farm == null || !farm.dimension().equals(level.dimension().location().toString())) return false;
        var chests = HomeFarms.storage(npc, level, farm);
        var harvest = npc.getNpcInventory().farmHarvest();
        if (!harvest.isEmpty()) {
            job = planDelivery(level, chests, harvest);
        } else {
            job = planHarvest(level, chests);
        }
        return job != null;
    }

    @Nullable private Job planHarvest(ServerLevel level, List<BlockPos> chests) {
        var candidates = farm.beds().stream().filter(pos -> matureCrop(level, pos) != null)
            .sorted(Comparator.comparingDouble(pos -> pos.distSqr(npc.blockPosition()))).limit(24).toList();
        for (BlockPos pos : candidates) {
            var crop = HomeFarms.crop(level, pos);
            if (crop == null || !crop.outputs().stream().allMatch(item -> hasSpace(level, chests, new ItemStack(item)))) continue;
            var route = route(npc, level, pos);
            if (route != null) return new Job(pos, route, null);
        }
        return null;
    }

    @Nullable private Job planDelivery(ServerLevel level, List<BlockPos> chests, List<ItemStack> harvest) {
        for (var stack : harvest) {
            for (BlockPos pos : chests) {
                if (!accepts(level, pos, stack)) continue;
                var route = route(npc, level, pos);
                if (route != null) return new Job(pos, route, stack);
            }
        }
        return null;
    }

    private boolean hasSpace(ServerLevel level, List<BlockPos> chests, ItemStack stack) {
        return chests.stream().anyMatch(pos -> accepts(level, pos, stack));
    }

    private boolean accepts(ServerLevel level, BlockPos pos, ItemStack stack) {
        var chest = HomeSupplies.chest(level, pos);
        var marked = HomeChestOrders.target(npc, HomeChestOrders.Purpose.FARM);
        return marked == null ? HomeSupplies.acceptsHarvest(chest, stack)
            : marked.equals(pos) && HomeSupplies.hasSpace(chest, stack);
    }

    @Override public void start() {
        working = true;
        npc.endResting();
        travelToJob();
    }

    private void travelToJob() {
        deadline = npc.level().getGameTime() + TIMEOUT;
        if (job.route().path() != null && !npc.getNavigation().moveTo(job.route().path(), 1.0)) job = null;
    }

    @Override public boolean canContinueToUse() {
        return job != null && npc.level() instanceof ServerLevel level && level.getGameTime() < deadline
            && level.hasChunkAt(job.target()) && available();
    }

    @Override public void tick() {
        if (job == null || !(npc.level() instanceof ServerLevel level)) return;
        BlockPos target = job.target();
        var point = Vec3.atCenterOf(target);
        npc.getLookControl().setLookAt(point.x, point.y, point.z);
        if (!inReach(npc, level, npc.getEyePosition(), target)) {
            if (npc.getNavigation().isDone()) job = null;
            return;
        }
        npc.getNavigation().stop();
        if (!EventHooks.canEntityGrief(level, npc)) {
            job = null;
            return;
        }
        if (job.delivery() == null) harvest(level, target);
        else deliver(level, target, job.delivery());
        var cargo = npc.getNpcInventory().farmHarvest();
        job = cargo.isEmpty() ? null : planDelivery(level, HomeFarms.storage(npc, level, farm), cargo);
        if (job != null) travelToJob();
    }

    @Nullable private static CropBlock matureCrop(ServerLevel level, BlockPos pos) {
        if (HomeFarms.crop(level, pos) == null) return null;
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state) ? crop : null;
    }

    private void harvest(ServerLevel level, BlockPos pos) {
        var crop = matureCrop(level, pos);
        if (crop == null) return;
        var state = level.getBlockState(pos);
        var plan = HomeFarms.crop(level, pos);
        if (plan == null) return;
        var drops = new ArrayList<>(Block.getDrops(state, level, pos, null, npc, ItemStack.EMPTY));
        boolean reservedSeed = false;
        for (var stack : drops) {
            if (stack.is(plan.seed())) {
                stack.shrink(1);
                reservedSeed = true;
                break;
            }
        }
        drops.removeIf(ItemStack::isEmpty);
        var inventory = npc.getNpcInventory();
        if (!reservedSeed && !inventory.hasInCargo(plan.seed())) return;
        var chests = HomeFarms.storage(npc, level, farm);
        if (!inventory.canCarryFarmHarvest(drops) || drops.stream().anyMatch(stack -> !hasSpace(level, chests, stack))) return;

        var young = crop.getStateForAge(0);
        var snapshot = BlockSnapshot.create(level.dimension(), level, pos);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        if (!level.setBlock(pos, young, flags)) return;
        if (EventHooks.onBlockPlace(npc, snapshot, Direction.UP) || !level.getBlockState(pos).equals(young)
            || (!reservedSeed && !inventory.consumeFromCargo(plan.seed()))) {
            if (level.getBlockState(pos).equals(young)) snapshot.restore(flags);
            return;
        }
        inventory.storeFarmHarvest(drops);
        level.updateNeighborsAt(pos, state.getBlock());
        state.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_ALL);
        young.updateNeighbourShapes(level, pos, Block.UPDATE_ALL);
        young.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_ALL);
        npc.swing(InteractionHand.MAIN_HAND);
        level.levelEvent(2001, pos, Block.getId(state));
    }

    private void deliver(ServerLevel level, BlockPos pos, ItemStack selected) {
        var chest = HomeSupplies.chest(level, pos);
        if (chest == null) return;
        var inventory = npc.getNpcInventory();
        var stack = inventory.farmHarvest().stream().filter(item -> ItemStack.isSameItemSameComponents(item, selected))
            .findFirst().orElse(ItemStack.EMPTY);
        if (stack.isEmpty()) return;
        var marked = HomeChestOrders.target(npc, HomeChestOrders.Purpose.FARM);
        if (marked != null && !marked.equals(pos)) return;
        int moved = marked == null ? HomeSupplies.storeHarvest(chest, stack) : HomeSupplies.store(chest, stack);
        if (moved == 0) return;
        inventory.deliveredFarmHarvest(stack, moved);
        HomeChestAnimation.open(level, pos, chest);
    }

    @Override public void stop() {
        working = false;
        job = null;
        npc.getNavigation().stop();
    }

    @Nullable static Route route(AutoGunOperator npc, ServerLevel level, BlockPos target) {
        if (inReach(npc, level, npc.getEyePosition(), target)) return new Route(null);
        var stands = new ArrayList<BlockPos>();
        for (BlockPos pos : BlockPos.betweenClosed(target.offset(-2, -1, -2), target.offset(2, 1, 2))) {
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()) continue;
            var eye = Vec3.atBottomCenterOf(pos).add(0, npc.getEyeHeight(), 0);
            if (inReach(npc, level, eye, target) && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()) stands.add(pos.immutable());
        }
        stands.sort(Comparator.comparingDouble(pos -> pos.distSqr(npc.blockPosition())));
        for (var stand : stands.stream().limit(8).toList()) {
            var path = npc.getNavigation().createPath(stand, 0);
            if (path != null && path.canReach()) return new Route(path);
        }
        return null;
    }

    static boolean inReach(AutoGunOperator npc, ServerLevel level, Vec3 eye, BlockPos target) {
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
