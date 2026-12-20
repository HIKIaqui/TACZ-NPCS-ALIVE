package mod.cdv.tnpc.settlement;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Settlement and bed ownership belong to the world rather than the entity that founded the site. */
public final class SettlementLedger extends SavedData {
    private static final String MEMBER = "tnpcSettlement";
    private static final int NEARBY = 24;
    private static final Factory<SettlementLedger> FACTORY = new Factory<>(SettlementLedger::new, SettlementLedger::load);

    // A fixed center keeps new housing within walking distance instead of chaining settlements across a biome.
    static final int VILLAGE_RADIUS = 40;

    static final class Village {
        final UUID id;
        final Site anchor;
        final List<Site> homes = new ArrayList<>();
        final Map<String, Site> support = new LinkedHashMap<>();
        long nextSurvey;
        @Nullable String supportBlocker;

        Village(UUID id, Site anchor) {
            this.id = id;
            this.anchor = anchor;
        }

        int population() {
            return homes.stream().mapToInt(home -> home.residents.size()).sum();
        }

        double distance(BlockPos pos) {
            return anchor.origin.distSqr(pos);
        }
    }

    static final class Site {
        final UUID id;
        final String faction;
        final BlockPos origin;
        Village village;
        final Map<ResourceLocation, Long> pending = new LinkedHashMap<>();
        long productionDay = Long.MIN_VALUE;
        final Map<UUID, BlockPos> residents = new LinkedHashMap<>();
        final Set<UUID> applicants = new LinkedHashSet<>();
        @Nullable BuildingPlan completed;
        @Nullable BuildingPlan project;
        @Nullable String upgradeBlocker;
        List<BuildingPlan.Piece> work = List.of();
        final BitSet finished = new BitSet();

        Site(UUID id, String faction, BlockPos origin) {
            this.id = id;
            this.faction = faction;
            this.origin = origin.immutable();
        }

        void start(BuildingPlan plan) {
            project = plan;
            work = plan.workFrom(completed);
            finished.clear();
            upgradeBlocker = null;
        }

        BuildingPlan layout() {
            if (project != null) return project;
            if (completed != null) return completed;
            throw new IllegalStateException("Settlement has no layout");
        }

        AABB bounds() {
            var planned = layout().bounds(origin);
            return completed == null ? planned : planned.minmax(completed.bounds(origin));
        }

        int capacity() {
            return completed == null ? 0 : completed.capacity();
        }

        boolean waitingForUpgrade() {
            return project == null && completed != null && !applicants.isEmpty() && residents.size() >= capacity();
        }

        boolean owns(Site building) {
            return this == building || village != null && village == building.village;
        }

        BlockPos center() {
            var size = layout().size();
            return origin.offset(size.getX() / 2, 0, size.getZ() / 2);
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putString("faction", faction);
            tag.putLong("origin", origin.asLong());
            if (completed != null) tag.put("completed", completed.save());
            if (project != null) tag.put("project", project.save());
            tag.putLongArray("finished", finished.toLongArray());
            var members = new ListTag();
            residents.forEach((npc, bed) -> members.add(member(npc, bed)));
            applicants.forEach(npc -> members.add(member(npc, null)));
            tag.put("members", members);
            if (village != null) tag.putUUID("village", village.id);
            if (productionDay != Long.MIN_VALUE) tag.putLong("productionDay", productionDay);
            if (!pending.isEmpty()) {
                var remaining = new CompoundTag();
                pending.forEach((item, count) -> remaining.putLong(item.toString(), count));
                tag.put("pending", remaining);
            }
            return tag;
        }

        private static CompoundTag member(UUID npc, @Nullable BlockPos bed) {
            var tag = new CompoundTag();
            tag.putUUID("npc", npc);
            if (bed != null) tag.putLong("bed", bed.asLong());
            return tag;
        }

        static Site load(CompoundTag tag) {
            var site = new Site(tag.getUUID("id"), tag.getString("faction"), BlockPos.of(tag.getLong("origin")));
            if (tag.contains("completed", Tag.TAG_COMPOUND)) site.completed = BuildingPlan.load(tag.getCompound("completed"));
            if (tag.contains("project", Tag.TAG_COMPOUND)) {
                site.start(BuildingPlan.load(tag.getCompound("project")));
                var bits = BitSet.valueOf(tag.getLongArray("finished"));
                site.finished.or(bits.get(0, site.work.size()));
            }
            site.layout();
            if (tag.contains("productionDay", Tag.TAG_LONG)) site.productionDay = tag.getLong("productionDay");
            var remaining = tag.getCompound("pending");
            for (String key : remaining.getAllKeys()) {
                if (remaining.getLong(key) > 0) site.pending.put(ResourceLocation.parse(key), remaining.getLong(key));
            }
            var members = tag.getList("members", Tag.TAG_COMPOUND);
            for (int i = 0; i < members.size(); i++) {
                var member = members.getCompound(i);
                UUID npc = member.getUUID("npc");
                if (member.contains("bed", Tag.TAG_LONG))
                    site.residents.put(npc, BlockPos.of(member.getLong("bed")));
                else site.applicants.add(npc);
            }
            return site;
        }
    }

    private final Map<UUID, Site> sites = new LinkedHashMap<>();
    private final Map<UUID, Village> villages = new LinkedHashMap<>();
    private final List<Site> buildings = new ArrayList<>();
    private final Map<UUID, Site> membership = new HashMap<>();
    private final Map<Long, List<Site>> byChunk = new HashMap<>();
    private final ListTag unreadable = new ListTag();
    private final ListTag unreadableSupport = new ListTag();
    private long lastDay = Long.MIN_VALUE;

    void tick(ServerLevel level) {
        if (villages.isEmpty()) return;
        long day = SettlementStorage.day(level);
        if (lastDay == day && level.getGameTime() % 100 != 0) return;
        lastDay = day;
        SettlementStorage.tick(level, this, day);
    }

    public static SettlementLedger get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "tacznpcs_settlements");
    }

    public static boolean hasAssignment(AutoGunOperator npc) {
        return npc.getPersistentData().hasUUID(MEMBER) && npc.level() instanceof ServerLevel level
            && get(level).siteFor(npc) != null;
    }

    @Nullable Site siteFor(AutoGunOperator npc) {
        return membership.get(npc.getUUID());
    }

    @Nullable static BlockPos bedFor(ServerLevel level, AutoGunOperator npc) {
        Site site = get(level).siteFor(npc);
        return site == null ? null : site.residents.get(npc.getUUID());
    }

    List<Site> nearby(BlockPos center, String faction) {
        var found = new ArrayList<Site>();
        for (int x = (center.getX() - NEARBY) >> 4; x <= (center.getX() + NEARBY) >> 4; x++) {
            for (int z = (center.getZ() - NEARBY) >> 4; z <= (center.getZ() + NEARBY) >> 4; z++) {
                for (Site site : byChunk.getOrDefault(ChunkPos.asLong(x, z), List.of())) {
                    if (site.faction.equals(faction) && site.origin.distSqr(center) <= NEARBY * NEARBY) found.add(site);
                }
            }
        }
        found.sort(Comparator.comparingDouble(site -> site.origin.distSqr(center)));
        return found;
    }

    Collection<Site> sites() { return sites.values(); }
    Collection<Village> villages() { return villages.values(); }

    boolean overlaps(AABB bounds, @Nullable Site except) {
        return buildings.stream().anyMatch(site -> site != except && site.bounds().intersects(bounds));
    }

    // Templates grow from their original corner. Reserve room for the center to move towards
    // the center of a 15x15 upgrade. A diagonal distance alone would allow the squares to overlap.
    boolean plotAvailable(BlockPos origin, BuildingPlan plan, @Nullable Site except) {
        for (var other : buildings) {
            if (other == except) continue;
            var size = other.layout().size();
            if (!separated(origin.getX(), plan.size().getX(), other.origin.getX(), size.getX())
                && !separated(origin.getZ(), plan.size().getZ(), other.origin.getZ(), size.getZ())) return false;
        }
        return true;
    }

    private static boolean separated(int a, int sizeA, int b, int sizeB) {
        int width = BuildingPlan.PLOT_SIZE;
        return a + Math.max(width, sizeA) / 2 + width <= b + (sizeB - 1) / 2
            || b + Math.max(width, sizeB) / 2 + width <= a + (sizeA - 1) / 2;
    }

    Site addSupport(Village village, String type, BlockPos origin, BuildingPlan plan) {
        if (!NpcSchematics.SUPPORT_TYPES.contains(type) || village.support.containsKey(type)
            || plan.capacity() != 0 || !plotAvailable(origin, plan, null))
            throw new IllegalArgumentException("Invalid or occupied plot for " + type);
        var child = new Site(UUID.randomUUID(), village.anchor.faction, origin);
        child.start(plan);
        child.village = village;
        village.support.put(type, child);
        buildings.add(child);
        setDirty();
        return child;
    }

    Site found(AutoGunOperator npc, BlockPos origin, BuildingPlan plan) {
        var site = new Site(UUID.randomUUID(), npc.getFactionId(), origin);
        site.start(plan);
        add(site, null);
        apply(site, npc);
        return site;
    }

    Site expandHousing(Site full, ConstructionSite.Plot plot) {
        var site = new Site(UUID.randomUUID(), full.faction, plot.origin());
        site.start(plot.plan());
        add(site, full.village.id);
        transferWaiting(full, site, full.applicants.size());
        return site;
    }

    void transferWaiting(Site from, Site to, int limit) {
        if (from == to || from.village != to.village || limit <= 0) return;
        var waiting = from.applicants.iterator();
        while (waiting.hasNext() && limit-- > 0) {
            var npc = waiting.next();
            waiting.remove();
            to.applicants.add(npc);
            membership.put(npc, to);
            setDirty();
        }
    }

    void apply(Site site, AutoGunOperator npc) {
        UUID id = npc.getUUID();
        if (membership.putIfAbsent(id, site) == null) {
            site.applicants.add(id);
            setDirty();
        }
        var data = npc.getPersistentData();
        if (site == membership.get(id) && (!data.hasUUID(MEMBER) || !data.getUUID(MEMBER).equals(site.id)))
            data.putUUID(MEMBER, site.id);
    }

    void release(AutoGunOperator npc) {
        UUID id = npc.getUUID();
        Site site = membership.remove(id);
        npc.getPersistentData().remove(MEMBER);
        if (site == null) return;
        site.residents.remove(id);
        site.applicants.remove(id);
        setDirty();
    }

    void beginUpgrade(Site site, BuildingPlan plan) {
        site.start(plan);
        setDirty();
    }

    void complete(Site site) {
        site.completed = site.project;
        site.project = null;
        site.work = List.of();
        site.finished.clear();
        setDirty();
    }

    void admit(ServerLevel level, Site site) {
        if (site.completed == null || site.applicants.isEmpty() || site.residents.size() >= site.capacity()) return;
        var occupied = new LinkedHashSet<>(site.residents.values());
        var waiting = site.applicants.iterator();
        for (var relative : site.completed.beds()) {
            if (!waiting.hasNext() || site.residents.size() >= site.capacity()) break;
            BlockPos pos = site.origin.offset(relative);
            if (occupied.contains(pos) || !usableBed(level, pos) || !bedHasAccess(level, pos)) continue;
            site.residents.put(waiting.next(), pos);
            waiting.remove();
            setDirty();
        }
    }

    static boolean usableBed(ServerLevel level, BlockPos head) {
        if (!level.hasChunkAt(head)) return false;
        var state = level.getBlockState(head);
        if (!(state.getBlock() instanceof BedBlock) || state.getValue(BedBlock.PART) != BedPart.HEAD) return false;
        BlockPos foot = head.relative(state.getValue(BedBlock.FACING).getOpposite());
        if (!level.hasChunkAt(foot)) return false;
        var other = level.getBlockState(foot);
        return other.is(state.getBlock()) && other.getValue(BedBlock.PART) == BedPart.FOOT
            && other.getValue(BedBlock.FACING) == state.getValue(BedBlock.FACING);
    }

    private static boolean bedHasAccess(ServerLevel level, BlockPos head) {
        BlockPos foot = head.relative(level.getBlockState(head).getValue(BedBlock.FACING).getOpposite());
        for (BlockPos part : List.of(head, foot)) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos stand = part.relative(side);
                if (level.hasChunkAt(stand) && level.getFluidState(stand).isEmpty()
                    && level.getBlockState(stand).getCollisionShape(level, stand).isEmpty()
                    && level.getBlockState(stand.above()).getCollisionShape(level, stand.above()).isEmpty()
                    && level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP)) return true;
            }
        }
        return false;
    }

    private void add(Site site, @Nullable UUID savedVillage) {
        // 2.8.0 houses have no village ID. Group them on first load without changing assigned beds.
        Village village = savedVillage == null ? villages.values().stream()
            .filter(v -> v.anchor.faction.equals(site.faction) && v.distance(site.origin) <= VILLAGE_RADIUS * VILLAGE_RADIUS)
            .min(Comparator.comparingDouble(v -> v.distance(site.origin))).orElse(null) : villages.get(savedVillage);
        if (village == null) {
            village = new Village(savedVillage == null ? site.id : savedVillage, site);
            villages.put(village.id, village);
        }
        if (!village.anchor.faction.equals(site.faction)) throw new IllegalArgumentException("Mismatched NPC village faction");
        site.village = village;
        village.homes.add(site);
        sites.put(site.id, site);
        buildings.add(site);
        site.residents.keySet().forEach(id -> membership.putIfAbsent(id, site));
        site.applicants.forEach(id -> membership.putIfAbsent(id, site));
        byChunk.computeIfAbsent(new ChunkPos(site.origin).toLong(), key -> new ArrayList<>()).add(site);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var entries = unreadable.copy();
        sites.values().forEach(site -> entries.add(site.save()));
        tag.put("sites", entries);
        var support = unreadableSupport.copy();
        villages.values().forEach(village -> village.support.forEach((type, building) -> {
            var entry = building.save();
            entry.putString("type", type);
            support.add(entry);
        }));
        tag.put("support", support);
        return tag;
    }

    static SettlementLedger load(CompoundTag tag, HolderLookup.Provider registries) {
        var ledger = new SettlementLedger();
        var entries = tag.getList("sites", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            var saved = entries.getCompound(i);
            try {
                ledger.add(Site.load(saved), saved.hasUUID("village") ? saved.getUUID("village") : null);
            } catch (RuntimeException failure) {
                ledger.unreadable.add(saved.copy());
                LogUtils.getLogger().error("Could not read an NPC settlement; its original data is retained", failure);
            }
        }
        var support = tag.getList("support", Tag.TAG_COMPOUND);
        for (int i = 0; i < support.size(); i++) {
            var saved = support.getCompound(i);
            try {
                var village = ledger.villages.get(saved.getUUID("village"));
                var type = saved.getString("type");
                var site = Site.load(saved);
                if (village == null || !site.faction.equals(village.anchor.faction) || site.layout().capacity() != 0
                    || !NpcSchematics.SUPPORT_TYPES.contains(type) || village.support.containsKey(type))
                    throw new IllegalArgumentException("Invalid village structure " + type);
                site.village = village;
                village.support.put(type, site);
                ledger.buildings.add(site);
            } catch (RuntimeException failure) {
                ledger.unreadableSupport.add(saved.copy());
                LogUtils.getLogger().error("Could not read an NPC outbuilding. Its data is retained", failure);
            }
        }
        return ledger;
    }
}
