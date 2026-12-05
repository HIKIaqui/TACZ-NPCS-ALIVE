package mod.cdv.tnpc.entity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import mod.cdv.tnpc.companion.Companions;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory.Notice;
import mod.cdv.tnpc.entity.ai.PlayerTargetVision;
import mod.cdv.tnpc.reputation.FactionExposure;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

public final class DamageEscapeEvents {
    private static final String PROJECTILE_ORIGIN = "tacznpcs:player_projectile_origin";
    private record FatalHit(Notice notice, @Nullable LivingDeathEvent death) {}
    private final Map<AutoGunOperator, FatalHit> fatalHits = new HashMap<>();

    @SubscribeEvent
    public void projectileSpawned(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide || event.loadedFromDisk()
            || !(event.getEntity() instanceof Projectile projectile)) return;
        var owner = projectile.getOwner();
        if (!(owner instanceof Player) && !(owner instanceof AutoGunOperator npc && Companions.active(npc))) return;

        var data = projectile.getPersistentData();
        if (data.contains(PROJECTILE_ORIGIN)) return;
        Vec3 position = projectile.position();
        var origin = new CompoundTag();
        origin.putDouble("x", position.x);
        origin.putDouble("y", position.y);
        origin.putDouble("z", position.z);
        data.put(PROJECTILE_ORIGIN, origin);
    }

    @SubscribeEvent
    public void damaged(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0 || !(event.getEntity().level() instanceof ServerLevel)) return;
        LivingEntity victim = event.getEntity();
        if (victim instanceof Player player && event.getSource().getEntity() instanceof AutoGunOperator npc
            && npc.isReturningMinorHit(player)) return;
        if (victim instanceof AutoGunOperator npc) {
            if (event.getSource().getEntity() instanceof LivingEntity attacker
                && (attacker instanceof Player || PlayerTargetVision.usesVisualTracking(npc, attacker))) {
                if (npc.isHandlingMinorHit()) return;
                long now = npc.level().getGameTime();
                String faction = attacker instanceof Player ? npc.getFactionId() : null;
                var notice = new Notice(damageOrigin(event.getSource(), attacker), now, null, faction);
                if (npc.isDeadOrDying()) {
                    fatalHits.put(npc, new FatalHit(notice, null));
                } else if (attacker instanceof Player player) {
                    reactToPlayerDamage(npc, player, notice);
                } else {
                    PlayerCombatAlerts.damaged(npc, notice);
                }
                return;
            }
            npc.reactToUnknownDanger(npc.position());
        }
        alarmAllies(victim);
    }

    public static void reactToPlayerDamage(AutoGunOperator npc, Player player, Notice notice) {
        PlayerCombatAlerts.damaged(npc, notice);
        if (player instanceof ServerPlayer serverPlayer && FactionExposure.canIdentifyAt(npc, serverPlayer, notice.origin())) {
            FactionExposure.identify(serverPlayer, npc.getFactionId(), notice.observedAt());
            var clue = npc.getPlayerAlert().unidentifiedAggression(npc.level().getGameTime());
            if (clue != null && clue.observedAt() == notice.observedAt()) npc.getPlayerAlert().identified(clue);
        }
    }

    public static Vec3 damageOrigin(DamageSource source, LivingEntity attacker) {
        if (source.getDirectEntity() instanceof Projectile projectile) {
            var data = projectile.getPersistentData();
            if (data.contains(PROJECTILE_ORIGIN, Tag.TAG_COMPOUND)) {
                var origin = data.getCompound(PROJECTILE_ORIGIN);
                return new Vec3(origin.getDouble("x"), origin.getDouble("y"), origin.getDouble("z"));
            }
            // A projectile already in an older save may have no launch position.
            return projectile.position();
        }
        Vec3 sourcePosition = source.getSourcePosition();
        return sourcePosition != null ? sourcePosition : attacker.position();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void died(LivingDeathEvent event) {
        if (event.getEntity() instanceof Player player && event.getSource().getEntity() instanceof AutoGunOperator npc
            && npc.isReturningMinorHit(player)) return;
        if (event.getEntity() instanceof AutoGunOperator npc && !npc.level().isClientSide
            && event.getSource().getEntity() instanceof LivingEntity attacker
            && (attacker instanceof Player || PlayerTargetVision.usesVisualTracking(npc, attacker))) {
            FatalHit hit = fatalHits.get(npc);
            if (hit != null) fatalHits.put(npc, new FatalHit(hit.notice(), event));
            return;
        }
        alarmAllies(event.getEntity());
    }

    @SubscribeEvent
    public void finishFatalHits(ServerTickEvent.Post event) {
        if (fatalHits.isEmpty()) return;
        var hits = new ArrayList<>(fatalHits.entrySet());
        fatalHits.clear();
        for (var entry : hits) {
            AutoGunOperator npc = entry.getKey();
            FatalHit hit = entry.getValue();
            if (npc.isRemoved()) continue;
            if (npc.isAlive()) {
                // A totem or another mod can keep the NPC alive after damage reaches zero health.
                PlayerCombatAlerts.damaged(npc, hit.notice());
            } else if (hit.death() != null && !hit.death().isCanceled()
                && !npc.getPlayerAlert().hasRecentDirectHit(hit.notice().observedAt())) {
                PlayerCombatAlerts.transferOnHitKill(npc, hit.notice());
            }
        }
    }

    @SubscribeEvent
    public void stopped(ServerStoppedEvent event) {
        fatalHits.clear();
    }

    private void alarmAllies(LivingEntity victim) {
        if (!(victim.level() instanceof ServerLevel level)) return;
        // 48 is the validated upper bound for allyAlertRadius. No chunk is forced to load.
        var candidates = level.getEntitiesOfClass(AutoGunOperator.class, victim.getBoundingBox().inflate(48),
            npc -> npc != victim && npc.isAlive() && npc.getTarget() == null);
        for (AutoGunOperator npc : candidates) {
            double radius = NpcBehaviorConfig.perceptionFor(npc.getTemplateId()).allyAlertRadius();
            if (radius <= 0 || npc.distanceToSqr(victim) > radius * radius) continue;
            var settings = NpcBehaviorConfig.damageEscapeFor(npc.getTemplateId());
            if (!settings.enabled() || !settings.reactToAllies() || npc.isOnAlert()
                || npc.getDamageEscapeMemory().active(level.getGameTime())
                || !npc.isAlliedTo(victim) || npc.isOpposedTo(victim)) continue;
            npc.reactToUnknownDanger(victim.position());
        }
    }
}
