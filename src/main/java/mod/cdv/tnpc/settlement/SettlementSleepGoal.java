package mod.cdv.tnpc.settlement;

import java.util.EnumSet;
import mod.cdv.tnpc.companion.CompanionHomes;
import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.companion.MerchantHomes;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.NpcWorkReach;
import mod.cdv.tnpc.entity.ai.NpcWorkReach.Route;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.BedBlock;
import org.jetbrains.annotations.Nullable;

public final class SettlementSleepGoal extends Goal {
    private final AutoGunOperator npc;
    @Nullable private BlockPos bed;
    @Nullable private Route route;
    private long nextCheck;
    private long deadline;

    public SettlementSleepGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    public static void wakeIfNeeded(AutoGunOperator npc, ServerLevel level) {
        if (npc.isSleeping() && (!night(level) || !SettlementWorkGoal.peaceful(npc)))
            npc.stopSleeping();
    }

    private static boolean night(ServerLevel level) {
        return level.dimensionType().hasSkyLight() && level.isNight();
    }

    @Override
    public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level) || !night(level) || !SettlementWorkGoal.peaceful(npc)) return false;
        if (npc.isSleeping()) {
            bed = npc.getSleepingPos().orElse(null);
            route = null;
            return bed != null;
        }
        if (level.getGameTime() < nextCheck) return false;
        nextCheck = level.getGameTime() + 80 + npc.getRandom().nextInt(20);
        bed = findBed(level);
        route = bed == null ? null : NpcWorkReach.route(npc, level, bed, 2);
        return route != null;
    }

    @Nullable
    private BlockPos findBed(ServerLevel level) {
        if (Companions.active(npc)) {
            var home = CompanionHomes.home(npc);
            return CompanionHomes.atHome(npc) && home != null && home.dimension().equals(level.dimension())
                ? CompanionHomes.findUnoccupiedBed(level, home.pos()) : null;
        }
        BlockPos shop = MerchantHomes.shop(npc, level);
        if (shop != null && !MerchantHomes.isEscorting(npc)) return CompanionHomes.findUnoccupiedBed(level, shop);
        if (!SettlementLedger.hasAssignment(npc)) return null;
        BlockPos pos = SettlementLedger.bedFor(level, npc);
        return pos != null && free(level, pos) ? pos : null;
    }

    private static boolean free(ServerLevel level, BlockPos pos) {
        return SettlementLedger.usableBed(level, pos) && !level.getBlockState(pos).getValue(BedBlock.OCCUPIED);
    }

    @Override
    public boolean canContinueToUse() {
        if (bed == null || !(npc.level() instanceof ServerLevel level) || !night(level)
            || !SettlementWorkGoal.peaceful(npc)) return false;
        if (npc.isSleeping()) return SettlementLedger.usableBed(level, bed);
        return level.getGameTime() < deadline && free(level, bed);
    }

    @Override
    public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void start() {
        npc.endResting();
        npc.setSprinting(false);
        npc.getNavigation().stop();
        deadline = npc.level().getGameTime() + 220;
        if (route != null && route.path() != null && !npc.getNavigation().moveTo(route.path(), 1.0)) bed = null;
    }

    @Override
    public void tick() {
        if (bed == null || npc.isSleeping() || !(npc.level() instanceof ServerLevel level)) return;
        if (free(level, bed) && NpcWorkReach.inReach(npc, level, npc.getEyePosition(), bed)) {
            npc.getNavigation().stop();
            npc.startSleeping(bed);
        } else if (npc.getNavigation().isDone()) {
            bed = null;
        }
    }

    @Override
    public void stop() {
        if (npc.isSleeping()) npc.stopSleeping();
        bed = null;
        route = null;
        npc.getNavigation().stop();
    }
}
