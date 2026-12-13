package mod.cdv.tnpc.reputation;

import java.util.*;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.DamageEscapeEvents;
import mod.cdv.tnpc.entity.PlayerCombatAlerts;
import mod.cdv.tnpc.inventory.NpcInventoryTrades;
import mod.cdv.tnpc.merchant.MerchantConfig;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/** Death attribution is captured once; apply after all death listeners can veto the event. */
@EventBusSubscriber(modid="tacznpcs")
public final class NpcKillReputation {
    private static final String APPLIED="tnpcKillReputationApplied";
    private record Pending(AutoGunOperator npc, ServerPlayer player, String faction, LivingDeathEvent event,
                           boolean exposedAtDeath, boolean witnessed, long observedAt, Integer merchantPenalty) {}
    private static final Map<UUID,Pending> pending=new LinkedHashMap<>();
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damaged(LivingDamageEvent.Post event) {
        if(event.getNewDamage()<=0 || !(event.getEntity() instanceof AutoGunOperator npc)
            || npc.level().isClientSide || !(event.getSource().getEntity() instanceof ServerPlayer player)) return;
        boolean tolerated=ReputationConfig.settings().allied(ReputationAccess.effective(npc,player));
        var data=ReputationData.get(player.server);int before=data.personal(player.getUUID(),npc.getUUID());
        int after=ReputationData.add(before,-5);data.personal(player.getUUID(),npc.getUUID(),after);
        if (!npc.isHandlingMinorHit()) respondToPlayerHit(npc, player, tolerated);
        if(after<before) NpcInventoryTrades.message(player,"Personal reputation ("+npc.getDisplayName().getString()+") "+(after-before));
    }

    public static void respondToPlayerHit(AutoGunOperator npc, ServerPlayer player, boolean tolerated) {
        if (tolerated) {
            if (npc.getTarget() == player) npc.setTarget(null);
        } else if (npc.isAlive()) {
            if (mod.cdv.tnpc.companion.Companions.owns(npc, player)) mod.cdv.tnpc.companion.Companions.dismiss(npc);
            if (npc.isOpposedTo(player)) npc.setTarget(player);
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if(!(event.getEntity() instanceof AutoGunOperator npc) || npc.level().isClientSide) return;
        var source=event.getSource().getEntity();
        // Projectiles, including TaCZ bullets, expose their shooter as the causing entity.
        // Environmental finishes may retain vanilla's player kill credit.
        var killer=source instanceof ServerPlayer player ? player : source==null && npc.getKillCredit() instanceof ServerPlayer player ? player : null;
        if (killer != null) {
            String faction = npc.getFactionId();
            boolean exposed = FactionExposure.isExposed(killer, faction);
            boolean witnessed = source == killer
                && PlayerCombatAlerts.hasWitness(npc, killer, DamageEscapeEvents.damageOrigin(event.getSource(), killer));
            var merchant = MerchantConfig.forNpc(npc);
            pending.put(npc.getUUID(), new Pending(npc, killer, faction, event, exposed, witnessed, npc.level().getGameTime(),
                merchant == null ? null : merchant.killReputationPenalty()));
        }
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) { flush(); }
    public static void flush() {
        var deaths=new ArrayList<>(pending.values());pending.clear();
        for(var death:deaths) {
            var npc=death.npc();
            if(death.event().isCanceled() || !npc.isDeadOrDying() || npc.getPersistentData().getBoolean(APPLIED)) continue;
            npc.getPersistentData().putBoolean(APPLIED,true);
            FactionExposure.recordKill(death.player(), death.faction(), death.observedAt());
            if (death.witnessed()) FactionExposure.identify(death.player(), death.faction(), death.observedAt());
            if (death.merchantPenalty() != null) {
                applyLoss(death.player(), death.faction(), death.merchantPenalty());
            } else if (death.exposedAtDeath() || death.witnessed()) {
                applyPenalty(death.player(), death.faction(), 1);
            } else {
                FactionExposure.recordUnseenKill(death.player(), death.faction(), death.observedAt());
            }
        }
    }

    public static boolean hasRecentKill(ServerPlayer player, String faction) {
        if (FactionExposure.hasRecentKill(player, faction)) return true;
        return pending.values().stream().anyMatch(death -> death.player() == player && faction.equals(death.faction())
            && !death.event().isCanceled() && death.npc().isDeadOrDying());
    }

    static void applyPenalty(ServerPlayer player, String faction, long kills) {
        applyLoss(player, faction, 5L * kills);
    }

    private static void applyLoss(ServerPlayer player, String faction, long amount) {
        var data = ReputationData.get(player.server);
        int before = data.faction(player.getUUID(), faction);
        int after = (int) Math.max(-ReputationConfig.LIMIT, before - amount);
        if (after == before) return;
        data.faction(player.getUUID(), faction, after);
        NpcInventoryTrades.message(player, "Faction reputation (" + faction + ") " + (after - before));
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { pending.clear(); }
}
