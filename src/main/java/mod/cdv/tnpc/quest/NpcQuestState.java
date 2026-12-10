package mod.cdv.tnpc.quest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/** NPC-owned state; independent of ticking entities so travel can reuse it later. */
public final class NpcQuestState {
    public record Active(String id, long serial, String dimension, BlockPos origin, long startedAt,
                         @Nullable BlockPos destination) {
        public Active(String id, long serial, String dimension, BlockPos origin, long startedAt) {
            this(id, serial, dimension, origin, startedAt, null);
        }
    }
    public record Round(String dimension, BlockPos origin) {}
    private long xp, completedCount, nextSerial, nextAssignmentAt;
    private long assignmentDay = Long.MIN_VALUE;
    private Round round;
    private final List<String> candidates = new ArrayList<>();
    private String pending = "";
    private Active active;
    private String lastCompleted = "";
    private QuestConfig.Settings appliedSettings;
    public long xp() { return xp; }
    public long completedCount() { return completedCount; }
    public Active active() { return active; }
    public String lastCompleted() { return lastCompleted; }
    public long nextAssignmentAt() { return nextAssignmentAt; }
    public boolean canStartRound(long day) { return day > assignmentDay; }
    @Nullable public Round round() { return round; }
    public List<String> candidates() { return Collections.unmodifiableList(candidates); }
    public String pending() { return pending; }
    public void select(String id) { pending = id; }
    public void beginRound(long day, String dimension, BlockPos origin, List<String> eligible) {
        assignmentDay = day;
        endRound();
        if (!eligible.isEmpty()) {
            round = new Round(dimension, origin.immutable());
            candidates.addAll(eligible);
        }
    }
    public void rejectPending() {
        candidates.remove(pending);
        pending = "";
        if (candidates.isEmpty()) endRound();
    }
    private void endRound() {
        round = null;
        candidates.clear();
        pending = "";
    }
    public void rememberDestination(BlockPos destination) {
        if (active != null) active = new Active(active.id(), active.serial(), active.dimension(), active.origin(),
            active.startedAt(), destination.immutable());
    }
    public QuestConfig.Settings appliedSettings() { return appliedSettings; }
    public void appliedSettings(QuestConfig.Settings settings) { appliedSettings = settings; }
    public void addXp(long amount) {
        if (amount < 0) throw new IllegalArgumentException("XP cannot be negative");
        xp = amount > Long.MAX_VALUE - xp ? Long.MAX_VALUE : xp + amount;
    }
    public boolean assign(String id, QuestLocation.Snapshot place, long now) {
        return assign(id, place.dimension(), place.position(), now, null);
    }
    public boolean assign(String id, String dimension, BlockPos origin, long now, @Nullable BlockPos destination) {
        if (nextSerial == Long.MAX_VALUE) return false;
        active = new Active(id, ++nextSerial, dimension, origin.immutable(), Math.max(0, now),
            destination == null ? null : destination.immutable());
        endRound();
        return true;
    }
    public void clear(long retryAt) { active = null; nextAssignmentAt = Math.max(0, retryAt); }
    public boolean complete(long expectedSerial, int reward) {
        if (reward < 0) throw new IllegalArgumentException("Reward cannot be negative");
        if (active == null || active.serial() != expectedSerial) return false;
        String id = active.id(); active = null; // Claim before granting: one reward per assignment.
        addXp(reward);
        if (completedCount < Long.MAX_VALUE) completedCount++;
        lastCompleted = id; nextAssignmentAt = 0;
        return true;
    }
    public void save(CompoundTag root) {
        CompoundTag data = new CompoundTag(); data.putInt("version", 1);
        data.putLong("xp", xp); data.putLong("completed", completedCount); data.putLong("nextSerial", nextSerial);
        data.putLong("nextAssignmentAt", nextAssignmentAt); data.putString("lastCompleted", lastCompleted);
        data.putLong("assignmentDay", assignmentDay);
        if (round != null) {
            var eligible = new ListTag();
            candidates.forEach(id -> eligible.add(StringTag.valueOf(id)));
            data.put("roundCandidates", eligible);
            data.putString("roundDimension", round.dimension());
            data.putLong("roundOrigin", round.origin().asLong());
            data.putString("roundPending", pending);
        }
        if (active != null) {
            CompoundTag a = new CompoundTag(); a.putString("id", active.id()); a.putLong("serial", active.serial());
            a.putString("dimension", active.dimension()); a.putLong("origin", active.origin().asLong());
            a.putLong("startedAt", active.startedAt());
            if (active.destination() != null) a.putLong("destination", active.destination().asLong());
            data.put("active", a);
        }
        root.put("tnpcQuests", data);
    }
    public void load(CompoundTag root) {
        CompoundTag data = root.getCompound("tnpcQuests");
        xp = Math.max(0, data.getLong("xp")); completedCount = Math.max(0, data.getLong("completed"));
        nextSerial = Math.max(0, data.getLong("nextSerial")); nextAssignmentAt = Math.max(0, data.getLong("nextAssignmentAt"));
        lastCompleted = data.getString("lastCompleted"); active = null; appliedSettings = null;
        assignmentDay = data.contains("assignmentDay", Tag.TAG_LONG) ? data.getLong("assignmentDay") : Long.MIN_VALUE;
        endRound();
        String dimension = data.getString("roundDimension");
        if (!dimension.isEmpty()) {
            ListTag eligible = data.getList("roundCandidates", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(eligible.size(), 1024); i++) candidates.add(eligible.getString(i));
            if (!candidates.isEmpty()) {
                round = new Round(dimension, BlockPos.of(data.getLong("roundOrigin")));
                String savedPending = data.getString("roundPending");
                if (candidates.contains(savedPending)) pending = savedPending;
            }
        }
        CompoundTag a = data.getCompound("active");
        if (!a.getString("id").isBlank() && a.getLong("serial") > 0 && !a.getString("dimension").isBlank()) {
            active = new Active(a.getString("id"), a.getLong("serial"), a.getString("dimension"),
                BlockPos.of(a.getLong("origin")), Math.max(0, a.getLong("startedAt")),
                a.contains("destination", Tag.TAG_LONG) ? BlockPos.of(a.getLong("destination")) : null);
            endRound();
            nextSerial = Math.max(nextSerial, active.serial());
        }
    }
}
