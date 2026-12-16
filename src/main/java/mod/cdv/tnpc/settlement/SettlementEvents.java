package mod.cdv.tnpc.settlement;

import java.util.Comparator;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

@EventBusSubscriber(modid = "tacznpcs")
public final class SettlementEvents {
    private SettlementEvents() {}

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof AutoGunOperator npc) || !(event.getLevel() instanceof ServerLevel level)) return;
        var reason = npc.getRemovalReason();
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED
            && reason != Entity.RemovalReason.CHANGED_DIMENSION) return;
        if (npc.isSleeping()) npc.stopSleeping();
        var ledger = SettlementLedger.get(level);
        if (ledger.siteFor(npc) != null) ledger.release(npc);
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("tacznpcs_settlements")
            .requires(source -> source.hasPermission(2))
            .executes(context -> {
                var source = context.getSource();
                Vec3 position = source.getPosition();
                var closest = SettlementLedger.get(source.getLevel()).sites().stream()
                    .sorted(Comparator.comparingDouble(site -> Vec3.atCenterOf(site.origin).distanceToSqr(position))).limit(12).toList();
                if (closest.isEmpty()) source.sendSuccess(() -> Component.literal("No NPC settlements in this dimension."), false);
                for (var site : closest) {
                    String project;
                    if (site.project != null) project = site.finished.cardinality() + "/" + site.work.size() + " pieces";
                    else if (!site.waitingForUpgrade()) project = "complete";
                    else if (site.upgradeBlocker == null) project = "upgrade pending";
                    else project = "upgrade blocked (" + site.upgradeBlocker + ")";
                    source.sendSuccess(() -> Component.literal(site.layout().id() + " at " + site.origin.toShortString()
                        + " | " + site.residents.size() + "/" + site.capacity() + " residents, "
                        + site.applicants.size() + " waiting | " + project), false);
                }
                return closest.size();
            }));
    }
}
