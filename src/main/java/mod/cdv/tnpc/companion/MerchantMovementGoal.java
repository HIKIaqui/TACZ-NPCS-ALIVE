package mod.cdv.tnpc.companion;

import java.util.EnumSet;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.merchant.MerchantConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;

public final class MerchantMovementGoal extends Goal {
    private final AutoGunOperator npc;
    private int nextPathTick;

    public MerchantMovementGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level) || !MerchantConfig.isMerchant(npc)
            || npc.isSleeping() || npc.getTarget() != null) return false;
        if (MerchantHomes.threat(npc) != null) return true;
        var guide = MerchantHomes.escort(npc, level);
        if (guide != null) return npc.distanceToSqr(guide) > 4 || !npc.getSensing().hasLineOfSight(guide);
        var shop = MerchantHomes.shop(npc, level);
        return shop != null && !MerchantHomes.insideShop(npc, level, shop);
    }

    @Override
    public boolean canContinueToUse() { return canUse(); }

    @Override
    public void start() {
        nextPathTick = npc.tickCount;
        npc.endResting();
    }

    @Override
    public void stop() {
        npc.getNavigation().stop();
        npc.setSprinting(false);
    }

    @Override
    public void tick() {
        if (!(npc.level() instanceof ServerLevel level) || npc.tickCount < nextPathTick) return;
        nextPathTick = npc.tickCount + 10;
        var threat = MerchantHomes.threat(npc);
        npc.setSprinting(threat != null);
        if (threat != null) {
            if (!npc.getNavigation().isDone()) return;
            Vec3 away = LandRandomPos.getPosAway(npc, 12, 3, threat);
            if (away != null) npc.getNavigation().moveTo(away.x, away.y, away.z, 1.25);
            return;
        }
        var guide = MerchantHomes.escort(npc, level);
        if (guide != null) {
            boolean catchingUp = npc.distanceToSqr(guide) > 144;
            npc.setSprinting(catchingUp);
            npc.getNavigation().moveTo(guide, catchingUp ? 1.2 : 1.0);
        } else {
            var shop = MerchantHomes.shop(npc, level);
            if (shop != null) npc.getNavigation().moveTo(shop.getX() + 0.5, shop.getY(), shop.getZ() + 0.5, 1.0);
        }
    }
}
