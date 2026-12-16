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

    static final class Site {
        final UUID id;
        final String faction;
        final BlockPos origin;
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
    private final Map<UUID, Site> membership = new HashMap<>();
    private final Map<Long, List<Site>> byChunk = new HashMap<>();
    private final ListTag unreadable = new ListTag();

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

    boolean overlaps(AABB bounds, @Nullable Site except) {
        return sites.values().stream().anyMatch(site -> site != except && site.bounds().intersects(bounds));
    }

    Site found(AutoGunOperator npc, BlockPos origin, BuildingPlan plan) {
        var site = new Site(UUID.randomUUID(), npc.getFactionId(), origin);
        site.start(plan);
        add(site);
        apply(site, npc);
        return site;
    }

    void apply(Site site, AutoGunOperator npc) {
        UUID id = npc.getUUID();
        if (membership.putIfAbsent(id, site) == null) {
            site.applicants.add(id);
            setDirty();
        }
        if (site == membership.get(id)) npc.getPersistentData().putUUID(MEMBER, site.id);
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

    private void add(Site site) {
        sites.put(site.id, site);
        site.residents.keySet().forEach(id -> membership.putIfAbsent(id, site));
        site.applicants.forEach(id -> membership.putIfAbsent(id, site));
        byChunk.computeIfAbsent(new ChunkPos(site.origin).toLong(), key -> new ArrayList<>()).add(site);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var entries = unreadable.copy();
        sites.values().forEach(site -> entries.add(site.save()));
        tag.put("sites", entries);
        return tag;
    }

    static SettlementLedger load(CompoundTag tag, HolderLookup.Provider registries) {
        var ledger = new SettlementLedger();
        var entries = tag.getList("sites", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            var saved = entries.getCompound(i);
            try {
                ledger.add(Site.load(saved));
            } catch (RuntimeException failure) {
                ledger.unreadable.add(saved.copy());
                LogUtils.getLogger().error("Could not read an NPC settlement; its original data is retained", failure);
            }
        }
        return ledger;
    }
}
