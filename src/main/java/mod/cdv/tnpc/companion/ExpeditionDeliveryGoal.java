package mod.cdv.tnpc.companion;

import java.util.EnumSet;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.NpcWorkReach;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public final class ExpeditionDeliveryGoal extends Goal {
    private final AutoGunOperator npc;
    @Nullable private BlockPos destination;
    @Nullable private NpcWorkReach.Route route;
    private long nextCheck;
    private long deadline;
    private boolean working;

    public ExpeditionDeliveryGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    public boolean working() { return working; }

    private boolean available() {
        return CompanionHomes.atHome(npc) && npc.getNpcInventory().hasExpeditionLoot()
            && npc.getTarget() == null && !npc.isOnAlert() && !npc.isOnFire()
            && !npc.isLeashed() && !npc.isPassenger() && !npc.isVehicle() && NpcConversations.partner(npc) == null;
    }

    @Override public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level) || level.getGameTime() < nextCheck || !available()) return false;
        nextCheck = level.getGameTime() + 60;
        var home = CompanionHomes.home(npc);
        var pos = HomeChestOrders.target(npc, HomeChestOrders.Purpose.LOOT);
        if (home == null || !home.dimension().equals(level.dimension()) || pos == null) return false;
        var chest = HomeSupplies.chest(level, pos);
        if (chest == null || npc.getNpcInventory().expeditionLoot().stream().noneMatch(stack -> HomeSupplies.hasSpace(chest, stack)))
            return false;
        var planned = NpcWorkReach.route(npc, level, pos, 1);
        if (planned == null) return false;
        destination = pos;
        route = planned;
        return true;
    }

    @Override public void start() {
        if (route == null) return;
        working = true;
        deadline = npc.level().getGameTime() + 240;
        npc.endResting();
        if (route.path() != null && !npc.getNavigation().moveTo(route.path(), 1.0)) destination = null;
    }

    @Override public boolean canContinueToUse() {
        return destination != null && npc.level().getGameTime() < deadline && available()
            && destination.equals(HomeChestOrders.target(npc, HomeChestOrders.Purpose.LOOT));
    }

    @Override public void tick() {
        if (destination == null || !(npc.level() instanceof ServerLevel level)) return;
        var target = Vec3.atCenterOf(destination);
        npc.getLookControl().setLookAt(target.x, target.y, target.z);
        if (!NpcWorkReach.inReach(npc, level, npc.getEyePosition(), destination)) {
            if (npc.getNavigation().isDone()) destination = null;
            return;
        }
        npc.getNavigation().stop();
        var chest = HomeSupplies.chest(level, destination);
        if (chest != null) {
            var inventory = npc.getNpcInventory();
            boolean opened = false;
            for (var stack : inventory.expeditionLoot()) {
                int moved = HomeSupplies.store(chest, stack);
                if (moved <= 0) continue;
                inventory.deliveredExpeditionLoot(stack, moved);
                opened = true;
            }
            if (opened) HomeChestAnimation.open(level, destination, chest);
        }
        destination = null;
    }

    @Override public void stop() {
        working = false;
        destination = null;
        route = null;
        npc.getNavigation().stop();
    }
}
