package mod.cdv.tnpc.settlement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.NpcWorkReach;
import mod.cdv.tnpc.entity.ai.NpcWorkReach.Route;
import mod.cdv.tnpc.merchant.MerchantConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

public final class SettlementWorkGoal extends Goal {
    private static final int ACTION_INTERVAL = 8;
    private static final int SITE_RETRY = 120;
    private static final int SUPPLY_RETRY = 60;
    private static final int WALK_TIMEOUT = 220;
    private final AutoGunOperator npc;
    private long nextCheck;
    private long deadline;
    @Nullable private Job job;

    @FunctionalInterface
    private interface Work { boolean perform(ServerLevel level); }

    private record Job(BlockPos position, Route route, Work work) {}

    public SettlementWorkGoal(AutoGunOperator npc) {
        this.npc = npc;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    static boolean peaceful(AutoGunOperator npc) {
        return npc.isAlive() && !npc.isNoAi() && npc.getTarget() == null && !npc.isOnAlert() && !npc.isOnFire()
            && !npc.isPassenger() && !npc.isVehicle() && !npc.isLeashed() && NpcConversations.partner(npc) == null;
    }

    private boolean available() {
        return peaceful(npc) && !npc.isSleeping() && !Companions.active(npc) && !MerchantConfig.isMerchant(npc);
    }

    @Override
    public boolean canUse() {
        if (!(npc.level() instanceof ServerLevel level) || !available() || level.getGameTime() < nextCheck) return false;
        nextCheck = level.getGameTime() + SITE_RETRY + npc.getRandom().nextInt(20);
        if (!NpcSchematics.enabled() && !SettlementLedger.hasAssignment(npc)) return false;
        var ledger = SettlementLedger.get(level);
        var site = chooseSite(level, ledger);
        if (site == null) return false;
        ledger.admit(level, site);
        if (!EventHooks.canEntityGrief(level, npc)) {
            if (site.waitingForUpgrade()) site.upgradeBlocker = "NPC block changes are disabled here";
            return false;
        }
        if (site.waitingForUpgrade() && site.completed != null) tryUpgrade(level, ledger, site, site.completed);
        if (site.project == null) return false;
        job = planJob(level, ledger, site);
        nextCheck = level.getGameTime() + (job == null ? SUPPLY_RETRY : ACTION_INTERVAL);
        return job != null;
    }

    @Nullable
    private SettlementLedger.Site chooseSite(ServerLevel level, SettlementLedger ledger) {
        var existing = ledger.siteFor(npc);
        if (existing != null) {
            if (existing.faction.equals(npc.getFactionId())) return existing;
            ledger.release(npc);
        }
        for (var nearby : ledger.nearby(npc.blockPosition(), npc.getFactionId())) {
            if (nearby.project != null || nearby.residents.size() < nearby.capacity()
                || nearby.completed != null && !NpcSchematics.upgrades(nearby.completed, npc).isEmpty()) {
                ledger.apply(nearby, npc);
                return nearby;
            }
        }
        if (!EventHooks.canEntityGrief(level, npc)) return null;
        var candidates = ordered(NpcSchematics.baseShelters(npc));
        for (var model : candidates) {
            var origin = ConstructionSite.find(npc, level, ledger, model.plan(), NpcSchematics.upgrades(model.plan(), npc));
            if (origin != null) return ledger.found(npc, origin, model.plan());
        }
        return null;
    }

    private void tryUpgrade(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site, BuildingPlan previous) {
        String blocker = null;
        for (var model : ordered(NpcSchematics.upgrades(previous, npc))) {
            var upgrade = ConstructionSite.prepareUpgrade(level, site.origin, model, previous);
            var plan = upgrade.plan();
            if (plan == null) {
                if (blocker == null) blocker = upgrade.blocker();
                continue;
            }
            if (ledger.overlaps(plan.bounds(site.origin).inflate(1), site)) {
                if (blocker == null) blocker = "the annex overlaps another settlement";
                continue;
            }
            ledger.beginUpgrade(site, plan);
            return;
        }
        if (blocker != null) site.upgradeBlocker = blocker;
        else if (!NpcSchematics.hasDeclaredUpgrade(previous)) site.upgradeBlocker = "no further upgrade configured";
        else if (site.upgradeBlocker == null) site.upgradeBlocker = "no upgrade matches loadout " + npc.getTemplateId();
    }

    private List<NpcSchematics.Model> ordered(List<NpcSchematics.Model> candidates) {
        var shuffled = new ArrayList<>(candidates);
        for (int i = shuffled.size() - 1; i > 0; i--)
            Collections.swap(shuffled, i, npc.getRandom().nextInt(i + 1));
        shuffled.sort(Comparator.comparingInt((NpcSchematics.Model model) -> model.definition().specificity()).reversed());
        return shuffled;
    }

    @Nullable private Job planJob(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site) {
        var missing = new LinkedHashSet<Item>();
        int routes = 0;
        boolean waitingForExcavation = false;
        for (int index = site.finished.nextClearBit(0); index < site.work.size(); index = site.finished.nextClearBit(index + 1)) {
            var piece = site.work.get(index);
            // Building on top of an unfinished cut could block access to the soil.
            if (waitingForExcavation && !piece.excavating()) return null;
            if (ConstructionSite.matches(level, site, piece)) {
                site.finished.set(index);
                ledger.setDirty();
                continue;
            }
            if (piece.excavating()) waitingForExcavation = true;
            if (!ConstructionSite.ready(level, site, piece)) continue;
            Item material = piece.item();
            if (!piece.removing() && material == Items.AIR) continue;
            if (piece.removing() || npc.getNpcInventory().hasInCargo(material)) {
                if (routes++ >= 8) continue;
                BlockPos pos = site.origin.offset(piece.cells().getFirst().pos());
                var occupied = ConstructionSite.occupiedByWork(level, site.origin, piece);
                if (occupied.stream().anyMatch(box -> !level.getEntitiesOfClass(LivingEntity.class, box, mob -> mob != npc && mob.isAlive()).isEmpty()))
                    continue;
                Route route = NpcWorkReach.route(npc, level, pos, 4, box -> occupied.stream().noneMatch(box::intersects));
                if (route != null) {
                    int step = index;
                    var phase = site.project;
                    return new Job(pos, route, world -> place(world, ledger, site, step, phase));
                }
            } else missing.add(material);
        }
        if (finishIfReady(level, ledger, site)) return null;
        for (Item item : missing) {
            var supplies = supplies(level, ledger, site, item);
            if (supplies != null) return supplies;
        }
        return null;
    }

    private boolean finishIfReady(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site) {
        if (site.project == null || site.finished.cardinality() != site.work.size()) return false;
        // Beds have to exist as complete pairs before they become housing slots.
        for (var relative : site.project.beds()) {
            if (!SettlementLedger.usableBed(level, site.origin.offset(relative))) {
                for (int index = 0; index < site.work.size(); index++) {
                    var piece = site.work.get(index);
                    if (!ConstructionSite.matches(level, site, piece)) site.finished.clear(index);
                }
                ledger.setDirty();
                return false;
            }
        }
        ledger.complete(site);
        ledger.admit(level, site);
        return true;
    }

    @Nullable private Job supplies(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site, Item needed) {
        List<Item> inputs = BuildingSupplies.logInputs(level, needed);
        for (Item log : inputs) {
            if (npc.getNpcInventory().hasInCargo(log))
                return new Job(npc.blockPosition(), new Route(null), world -> BuildingSupplies.craft(npc, world, log, needed));
        }
        var dropped = level.getEntitiesOfClass(ItemEntity.class, npc.getBoundingBox().inflate(12),
            item -> BuildingSupplies.mayPickUp(npc, item, needed, inputs));
        for (var entity : dropped.stream().sorted(Comparator.comparingDouble(npc::distanceToSqr)).limit(6).toList()) {
            var pos = entity.blockPosition();
            var route = NpcWorkReach.route(npc, level, pos, 3);
            if (route != null) return new Job(pos, route, world ->
                NpcWorkReach.inReach(npc, world, npc.getEyePosition(), entity.blockPosition())
                    && BuildingSupplies.pickUp(npc, entity, needed, inputs));
        }
        if (needed == Items.DIRT) {
            int minY = site.origin.getY() - 1;
            for (BlockPos pos : BuildingSupplies.soilSources(level, npc, ledger, minY)) {
                var footing = new AABB(pos).expandTowards(0, 1, 0);
                var route = NpcWorkReach.route(npc, level, pos, 3, box -> !footing.intersects(box));
                if (route != null) return new Job(pos, route, world -> BuildingSupplies.digSoil(npc, world, ledger, pos, minY));
            }
            return null;
        }
        List<Item> wood = new ArrayList<>(inputs);
        if (needed.builtInRegistryHolder().is(ItemTags.LOGS)) wood.add(needed);
        if (wood.isEmpty()) return null;
        for (BlockPos pos : BuildingSupplies.trees(level, npc, ledger, wood)) {
            var route = NpcWorkReach.route(npc, level, pos, 4);
            if (route != null) return new Job(pos, route, world -> BuildingSupplies.harvest(npc, world, ledger, pos, wood));
        }
        return null;
    }

    @Override
    public boolean canContinueToUse() {
        return job != null && available() && npc.level().getGameTime() < deadline;
    }

    @Override
    public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void start() {
        deadline = npc.level().getGameTime() + WALK_TIMEOUT;
        npc.endResting();
        npc.setSprinting(false);
        npc.getNavigation().stop();
        if (job != null && job.route().path() != null && !npc.getNavigation().moveTo(job.route().path(), 1.0)) job = null;
    }

    @Override
    public void tick() {
        if (job == null || !(npc.level() instanceof ServerLevel level)) return;
        var pos = job.position();
        var target = Vec3.atCenterOf(pos);
        npc.getLookControl().setLookAt(target.x, target.y, target.z);
        if (npc.getNavigation().isDone() && NpcWorkReach.inReach(npc, level, npc.getEyePosition(), pos)) {
            npc.getNavigation().stop();
            boolean done = job.work().perform(level);
            job = null;
            nextCheck = level.getGameTime() + (done ? ACTION_INTERVAL : SUPPLY_RETRY);
        } else if (npc.getNavigation().isDone()) {
            job = null;
            nextCheck = level.getGameTime() + SUPPLY_RETRY;
        }
    }

    @Override
    public void stop() {
        job = null;
        npc.getNavigation().stop();
    }

    private boolean place(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site, int index, BuildingPlan phase) {
        if (site.project != phase || site.finished.get(index) || ledger.siteFor(npc) != site) return false;
        var piece = site.work.get(index);
        if (!ConstructionSite.matches(level, site, piece) && !ConstructionSite.apply(npc, level, site, piece)) return false;
        site.finished.set(index);
        ledger.setDirty();
        finishIfReady(level, ledger, site);
        return true;
    }
}
