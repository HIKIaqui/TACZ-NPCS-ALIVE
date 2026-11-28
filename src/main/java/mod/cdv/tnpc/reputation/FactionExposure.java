package mod.cdv.tnpc.reputation;

import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.ai.PlayerTargetVision;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerWakeUpEvent;

/** The factions that have identified this player, independent of reputation scores. */
@EventBusSubscriber(modid = "tacznpcs")
public final class FactionExposure {
    public static final double IDENTIFICATION_RADIUS_SQR = 10.0 * 10.0;

    private static final int DAY_TICKS = 24_000;
    private static final String EXPOSURE = "tacznpcs:faction_exposure";
    private static final String FACTIONS = "factions";
    private static final String LAST_SLEEP = "lastSleep";
    private static final String INCIDENT = "incident";
    private static final String IDENTIFIED = "identified";
    private static final String LAST_KILL = "lastKill";
    private static final String UNSEEN_KILLS = "unseenKills";
    private static final String KILL_TICK = "tick";
    private static final String KILL_COUNT = "count";

    private FactionExposure() {}

    public static boolean isExposed(ServerPlayer player, String faction) {
        if (!(player.getPersistentData().get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag persisted)
            || !(persisted.get(EXPOSURE) instanceof CompoundTag exposure)
            || !(exposure.get(FACTIONS) instanceof CompoundTag factions)
            || !(factions.get(faction) instanceof CompoundTag entry)
            || !entry.contains(IDENTIFIED, Tag.TAG_LONG)) return false;
        return withinDay(player.server.overworld().getGameTime(), entry.getLong(IDENTIFIED));
    }

    public static boolean hasRecentKill(ServerPlayer player, String faction) {
        CompoundTag entry = exposure(player).getCompound(FACTIONS).getCompound(faction);
        return entry.contains(LAST_KILL, Tag.TAG_LONG)
            && withinDay(player.server.overworld().getGameTime(), entry.getLong(LAST_KILL));
    }

    public static void recordKill(ServerPlayer player, String faction, long deathTick) {
        CompoundTag exposure = exposure(player);
        if (exposure.contains(LAST_SLEEP, Tag.TAG_LONG) && deathTick <= exposure.getLong(LAST_SLEEP)) return;
        CompoundTag factions = exposure.getCompound(FACTIONS);
        CompoundTag entry = factions.getCompound(faction);
        entry.putLong(LAST_KILL, deathTick);
        factions.put(faction, entry);
        exposure.put(FACTIONS, factions);
        save(player, exposure);
    }

    public static boolean canIdentifyAt(AutoGunOperator witness, ServerPlayer player, Vec3 point) {
        return !player.isCreative() && player.distanceToSqr(point) <= IDENTIFICATION_RADIUS_SQR
            && PlayerTargetVision.isInRangeAndCone(witness, player, witness.getDetectionRange())
            && witness.hasLineOfSight(player);
    }

    public static void identify(ServerPlayer player, String faction, long observedAt) {
        CompoundTag exposure = exposure(player);
        if (exposure.contains(LAST_SLEEP, Tag.TAG_LONG) && observedAt <= exposure.getLong(LAST_SLEEP)) return;

        CompoundTag factions = exposure.getCompound(FACTIONS);
        CompoundTag entry = factions.getCompound(faction);
        if (entry.contains(INCIDENT, Tag.TAG_LONG) && observedAt <= entry.getLong(INCIDENT)) return;

        entry.putLong(INCIDENT, observedAt);
        long now = player.server.overworld().getGameTime();
        entry.putLong(IDENTIFIED, now);
        long unseenKills = 0;
        for (Tag raw : entry.getList(UNSEEN_KILLS, Tag.TAG_COMPOUND)) {
            CompoundTag kill = (CompoundTag) raw;
            if (withinDay(now, kill.getLong(KILL_TICK))) unseenKills += kill.getInt(KILL_COUNT);
        }
        entry.remove(UNSEEN_KILLS);
        factions.put(faction, entry);
        exposure.put(FACTIONS, factions);
        save(player, exposure);
        if (unseenKills > 0) NpcKillReputation.applyPenalty(player, faction, unseenKills);
    }

    public static void recordUnseenKill(ServerPlayer player, String faction, long deathTick) {
        CompoundTag exposure = exposure(player);
        if (exposure.contains(LAST_SLEEP, Tag.TAG_LONG) && deathTick <= exposure.getLong(LAST_SLEEP)) return;
        if (isExposed(player, faction)) {
            // Another incident may have exposed the killer between death and the end of the tick.
            NpcKillReputation.applyPenalty(player, faction, 1);
            return;
        }

        CompoundTag factions = exposure.getCompound(FACTIONS);
        CompoundTag entry = factions.getCompound(faction);
        ListTag pending = entry.getList(UNSEEN_KILLS, Tag.TAG_COMPOUND);
        while (!pending.isEmpty() && !withinDay(deathTick, pending.getCompound(0).getLong(KILL_TICK))) {
            pending.remove(0);
        }
        CompoundTag last = pending.isEmpty() ? null : pending.getCompound(pending.size() - 1);
        if (last != null && last.getLong(KILL_TICK) == deathTick) {
            last.putInt(KILL_COUNT, last.getInt(KILL_COUNT) + 1);
        } else {
            var kill = new CompoundTag();
            kill.putLong(KILL_TICK, deathTick);
            kill.putInt(KILL_COUNT, 1);
            pending.add(kill);
        }
        entry.put(UNSEEN_KILLS, pending);
        factions.put(faction, entry);
        exposure.put(FACTIONS, factions);
        save(player, exposure);
    }

    private static boolean withinDay(long now, long recordedAt) {
        long elapsed = now - recordedAt;
        return elapsed >= 0 && elapsed < DAY_TICKS;
    }

    @SubscribeEvent
    public static void wokeUp(PlayerWakeUpEvent event) {
        // The server ends a completed night with stopSleepInBed(false, false).
        if (event.getEntity() instanceof ServerPlayer player && player.isSleeping()
            && !event.wakeImmediately() && !event.updateLevel()) {
            var exposure = new CompoundTag();
            exposure.putLong(LAST_SLEEP, player.server.overworld().getGameTime());
            save(player, exposure);
        }
    }

    private static CompoundTag exposure(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(EXPOSURE);
    }

    private static void save(ServerPlayer player, CompoundTag exposure) {
        CompoundTag persistent = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        persistent.put(EXPOSURE, exposure);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, persistent);
    }
}
