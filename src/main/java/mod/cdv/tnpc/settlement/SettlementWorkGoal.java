package mod.cdv.tnpc.settlement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.companion.HomeSupplies;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.NpcWorkReach;
import mod.cdv.tnpc.entity.ai.NpcWorkReach.Route;
import mod.cdv.tnpc.merchant.MerchantConfig;
import mod.cdv.tnpc.settlement.SettlementLedger.Site;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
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
        var home = chooseSite(level, ledger);
        if (home == null) return false;
        ledger.admit(level, home);
        if (!EventHooks.canEntityGrief(level, npc)) {
            if (home.waitingForUpgrade()) home.upgradeBlocker = "NPC block changes are disabled here";
            return false;
        }
        if (home.waitingForUpgrade() && home.completed != null)
            tryUpgrade(level, ledger, home, home.completed, NpcSchematics.upgrades(home.completed, npc));
        Site project = home.project != null ? home : supportWork(level, ledger, home);
        job = project == null ? null : planJob(level, ledger, project);
        var store = home.village.support.get(NpcSchematics.STORAGE);
        if (job == null && store != null && store.completed != null) job = housekeeping(level, home, project);
        if (job == null && project == null) return false;
        nextCheck = level.getGameTime() + (job == null ? SUPPLY_RETRY : ACTION_INTERVAL);
        return job != null;
    }

    @Nullable
    private SettlementLedger.Site chooseSite(ServerLevel level, SettlementLedger ledger) {
        var existing = ledger.siteFor(npc);
        if (existing != null) {
            if (existing.faction.equals(npc.getFactionId())) {
                // An applicant can be assigned to a new house while unloaded.
                ledger.apply(existing, npc);
                return existing;
            }
            ledger.release(npc);
        }
        var neighbors = ledger.nearby(npc.blockPosition(), npc.getFactionId());
        for (var nearby : neighbors) {
            if (nearby.project != null || nearby.residents.size() < nearby.capacity()
                || nearby.completed != null && !NpcSchematics.upgrades(nearby.completed, npc).isEmpty()) {
                ledger.apply(nearby, npc);
                return nearby;
            }
        }
        // A late arrival can request another home even after the last configured upgrade.
        if (!neighbors.isEmpty() && neighbors.getFirst().village.support.containsKey(NpcSchematics.STORAGE)) {
            ledger.apply(neighbors.getFirst(), npc);
            return neighbors.getFirst();
        }
        if (!EventHooks.canEntityGrief(level, npc)) return null;
        var candidates = ordered(NpcSchematics.baseShelters(npc));
        for (var model : candidates) {
            var origin = ConstructionSite.find(npc, level, ledger, model.plan(), NpcSchematics.upgrades(model.plan(), npc));
            if (origin != null) return ledger.found(npc, origin, model.plan());
        }
        return null;
    }

    @Nullable private Site supportWork(ServerLevel level, SettlementLedger ledger, Site home) {
        var village = home.village;
        if (home.completed == null || village.population() == 0) return null;
        // Nearby residents can help other households. Always finish one shared project before starting another.
        for (Site building : village.support.values()) if (building.project != null) return building;
        for (Site other : village.homes) if (other.project != null) return other;
        if (village.nextSurvey > level.getGameTime()) return null;
        int population = village.population();
        for (String type : NpcSchematics.SUPPORT_TYPES) {
            Site existing = village.support.get(type);
            if (existing != null) {
                var upgrades = NpcSchematics.supportUpgrades(type, existing.completed, npc, population);
                if (!upgrades.isEmpty()) {
                    tryUpgrade(level, ledger, existing, existing.completed, upgrades);
                    if (existing.project != null) return existing;
                }
                continue;
            }
            var models = ordered(NpcSchematics.supportModels(type, npc, population));
            if (models.isEmpty()) {
                if (type.equals(NpcSchematics.STORAGE)) break;
                continue;
            }
            for (var model : models) {
                var plot = ConstructionSite.findPlot(npc, level, ledger, village.anchor, model.plan());
                if (plot == null) continue;
                village.supportBlocker = null;
                return ledger.addSupport(village, type, plot.origin(), plot.plan());
            }
            village.nextSurvey = level.getGameTime() + 200;
            village.supportBlocker = "no suitable loaded plot for " + type;
            return null;
        }
        village.supportBlocker = null;
        // A queue at the final housing tier would otherwise stay attached to a full house forever.
        Site full = village.homes.stream().filter(other -> other.waitingForUpgrade()
            && !NpcSchematics.hasDeclaredUpgrade(other.completed)).findFirst().orElse(null);
        if (full == null) return null;
        for (Site other : village.homes) {
            int free = other.capacity() - other.residents.size() - other.applicants.size();
            if (free <= 0) continue;
            ledger.transferWaiting(full, other, free);
            ledger.admit(level, other);
            if (full.applicants.isEmpty()) return null;
        }
        for (Site other : village.homes) {
            if (other == full || other.completed == null || !other.applicants.isEmpty()) continue;
            var upgrades = NpcSchematics.upgrades(other.completed, npc);
            if (upgrades.isEmpty()) continue;
            tryUpgrade(level, ledger, other, other.completed, upgrades);
            if (other.project == null) continue;
            ledger.transferWaiting(full, other, other.project.capacity() - other.residents.size());
            return other;
        }
        var shelters = ordered(NpcSchematics.baseShelters(npc));
        for (var model : shelters) {
            var plot = ConstructionSite.findPlot(npc, level, ledger, village.anchor, model.plan());
            if (plot != null) return ledger.expandHousing(full, plot);
        }
        if (!shelters.isEmpty()) {
            village.nextSurvey = level.getGameTime() + 200;
            village.supportBlocker = "no suitable loaded plot for another home";
        }
        return null;
    }

    private void tryUpgrade(ServerLevel level, SettlementLedger ledger, Site site, BuildingPlan previous,
                            List<NpcSchematics.Model> candidates) {
        String blocker = null;
        for (var model : ordered(candidates)) {
            var upgrade = ConstructionSite.prepareUpgrade(level, site.origin, model, previous);
            var plan = upgrade.plan();
            if (plan == null) {
                if (blocker == null) blocker = upgrade.blocker();
                continue;
            }
            if (!ledger.plotAvailable(site.origin, plan, site) || ledger.overlaps(plan.bounds(site.origin), site)) {
                if (blocker == null) blocker = "the annex overlaps another reserved plot";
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
                var approach = approach(level, pos);
                if (approach != null) return approach;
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
        // A chest broken before the roof goes on must still be built before the warehouse opens.
        for (BlockPos relative : site.project.chests()) {
            var pos = site.origin.offset(relative);
            if (!level.hasChunkAt(pos)) return false;
            if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CHEST)) continue;
            for (int i = 0; i < site.work.size(); i++) {
                if (site.work.get(i).cells().getFirst().pos().equals(relative)) site.finished.clear(i);
            }
            ledger.setDirty();
            return false;
        }
        if (site.project.capacity() == 0 && site.completed == null)
            site.productionDay = SettlementStorage.day(level);
        ledger.complete(site);
        if (site.capacity() > 0) {
            ledger.admit(level, site);
            site.village.nextSurvey = level.getGameTime() + 200;
        }
        return true;
    }

    @Nullable private Job supplies(ServerLevel level, SettlementLedger ledger, SettlementLedger.Site site, Item needed) {
        List<Item> inputs = BuildingSupplies.logInputs(level, needed);
        for (Item log : inputs) {
            if (npc.getNpcInventory().hasInCargo(log))
                return new Job(npc.blockPosition(), new Route(null), world -> BuildingSupplies.craft(npc, world, log, needed));
        }
        var home = ledger.siteFor(npc);
        if (home == null || !home.owns(site)) return null;
        if (home.village.support.containsKey(NpcSchematics.STORAGE)) {
            if (SettlementStorage.full(npc)) {
                var unload = deposit(level, home, site);
                if (unload != null) return unload;
            }
            var pickup = fetch(level, home, site, needed, inputs);
            if (pickup != null) return pickup;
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
        var phase = site.project;
        for (BlockPos pos : BuildingSupplies.trees(level, npc, ledger, wood)) {
            var route = NpcWorkReach.route(npc, level, pos, 4);
            if (route != null) return new Job(pos, route, world -> site.project == phase
                && SettlementStorage.demand(site, needed) > 0 && BuildingSupplies.harvest(npc, world, ledger, pos, wood));
        }
        // A remote plot may have no natural trees within the worker's local search radius.
        var anchor = home.village.anchor.origin;
        if (anchor.distSqr(npc.blockPosition()) > 16 * 16 && level.hasChunkAt(anchor)) {
            var approach = approach(level, anchor);
            if (approach != null) return approach;
            var route = NpcWorkReach.route(npc, level, anchor, 3);
            if (route != null) return new Job(anchor, route, world -> true);
        }
        return null;
    }

    // Opposite plots can be farther apart than vanilla's path search range. Walk in stages.
    @Nullable private Job approach(ServerLevel level, BlockPos target) {
        var offset = Vec3.atCenterOf(target).subtract(npc.position());
        if (offset.horizontalDistanceSqr() <= 32 * 32) return null;
        var middle = BlockPos.containing(npc.position().add(offset.scale(18 / offset.horizontalDistance())));
        if (!level.hasChunkAt(middle)) return null;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, middle.getX(), middle.getZ());
        var waypoint = new BlockPos(middle.getX(), y - 1, middle.getZ());
        if (Math.abs(y - npc.blockPosition().getY()) > 6) return null;
        var route = NpcWorkReach.route(npc, level, waypoint, 2);
        return route == null ? null : new Job(waypoint, route, world -> true);
    }

    @Nullable private Job fetch(ServerLevel level, Site home, Site site, Item needed, List<Item> inputs) {
        var phase = site.project;
        for (boolean raw : new boolean[] { false, true }) {
            if (raw && inputs.isEmpty()) continue;
            Predicate<ItemStack> wanted = stack -> (raw ? inputs.contains(stack.getItem()) : stack.is(needed))
                && ItemStack.isSameItemSameComponents(stack, new ItemStack(stack.getItem()));
            Job fetch = visit(level, home, chest -> SettlementStorage.has(chest, wanted), pos -> world -> {
                if (site.project != phase || npc.getNpcInventory().hasInCargo(needed)) return false;
                int count = SettlementStorage.demand(site, needed);
                return SettlementStorage.take(world, home.village, pos, npc, wanted, Math.min(raw ? 4 : 16, count));
            });
            if (fetch != null) return fetch;
        }
        return null;
    }

    @Nullable private Job deposit(ServerLevel level, Site home, @Nullable Site project) {
        var extras = SettlementStorage.surplus(level, home.village, npc, project);
        if (extras.isEmpty()) return null;
        return visit(level, home, chest -> extras.stream().anyMatch(stack -> HomeSupplies.hasSpace(chest, stack)),
            pos -> world -> SettlementStorage.deposit(world, home.village, pos, npc, project));
    }

    @Nullable private Job housekeeping(ServerLevel level, Site home, @Nullable Site project) {
        var deposit = deposit(level, home, project);
        if (deposit != null) return deposit;
        if (SettlementStorage.full(npc) || !SettlementStorage.needsFood(npc)) return null;
        Predicate<ItemStack> food = stack -> SettlementStorage.meal(npc, stack);
        return visit(level, home, chest -> SettlementStorage.has(chest, food), pos -> world ->
            SettlementStorage.needsFood(npc) && SettlementStorage.take(world, home.village, pos, npc, food, 1));
    }

    @Nullable private Job visit(ServerLevel level, Site home, Predicate<Container> accepts, Function<BlockPos, Work> action) {
        var positions = SettlementStorage.positions(home.village).stream()
            .sorted(Comparator.comparingDouble(pos -> pos.distSqr(npc.blockPosition()))).toList();
        for (var pos : positions) {
            var chest = SettlementStorage.chest(level, home.village, pos);
            if (chest == null || !accepts.test(chest)) continue;
            var approach = approach(level, pos);
            if (approach != null) return approach;
            var route = NpcWorkReach.route(npc, level, pos, 2);
            if (route != null) return new Job(pos, route, world -> SettlementLedger.get(world).siteFor(npc) == home
                && home.faction.equals(npc.getFactionId()) && EventHooks.canEntityGrief(world, npc)
                && action.apply(pos).perform(world));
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
        var home = ledger.siteFor(npc);
        if (site.project != phase || site.finished.get(index) || home == null || !home.owns(site)
            || !home.faction.equals(npc.getFactionId())) return false;
        var piece = site.work.get(index);
        if (!ConstructionSite.matches(level, site, piece) && !ConstructionSite.apply(npc, level, site, piece)) return false;
        site.finished.set(index);
        ledger.setDirty();
        finishIfReady(level, ledger, site);
        return true;
    }
}
