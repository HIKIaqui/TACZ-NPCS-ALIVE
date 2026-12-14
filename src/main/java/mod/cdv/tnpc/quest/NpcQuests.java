package mod.cdv.tnpc.quest;

import java.util.ArrayList;
import java.util.List;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.merchant.MerchantConfig;
import mod.cdv.tnpc.merchant.MerchantDialogue.Line;
import mod.cdv.tnpc.travel.BiomeDestinations;
import mod.cdv.tnpc.travel.NpcTravel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

public final class NpcQuests {
    public static final ResourceLocation HEALTH_MODIFIER = ResourceLocation.fromNamespaceAndPath("tacznpcs", "quest_level_health");
    private NpcQuests() {}
    public static void tick(AutoGunOperator npc, ServerLevel level) {
        var settings = QuestConfig.settings();
        if (npc.getQuestState().appliedSettings() != settings) applyHealth(npc, true);
        if (!settings.enabled() || !npc.isAlive() || npc.isNoAi()
            || MerchantConfig.isMerchant(npc) || mod.cdv.tnpc.companion.Companions.active(npc)) return;
        // Spread checks across NPCs. No global entity scan and no per-tick world queries.
        int offset = Math.floorMod(npc.getUUID().hashCode(), settings.checkIntervalTicks());
        if (Math.floorMod((long)npc.tickCount + offset, settings.checkIntervalTicks()) == 0) check(npc, level);
    }
    public static boolean check(AutoGunOperator npc, ServerLevel level) {
        var settings = QuestConfig.settings();
        var state = npc.getQuestState();
        if (!settings.enabled() || !npc.isAlive() || MerchantConfig.isMerchant(npc) || mod.cdv.tnpc.companion.Companions.active(npc)) return false;
        long day = day(level);
        long now = level.getServer().overworld().getGameTime();
        String dimension = level.dimension().location().toString();
        var active = state.active();

        if (active != null) {
            if (state.canStartRound(day)) state.beginRound(day, dimension, npc.blockPosition(), List.of());
            var quest = settings.quests().get(active.id());
            if (quest == null || !quest.enabled()) {
                state.clear(0);
                return false;
            }
            if (!active.dimension().equals(dimension)) return false;
            if (active.destination() == null
                || QuestDefinition.horizontalDistanceSqr(npc.blockPosition(), active.destination()) <= 8 * 8) {
                var place = QuestLocation.inspect(level, npc.blockPosition(), List.of(quest));
                if (quest.completedAt(active, place) && state.complete(active.serial(), quest.xp())) {
                    applyHealth(npc, true);
                    return true;
                }
            }
            // Manual assignments and saves made before destinations existed can still acquire one.
            if (active.destination() == null && isBiomeTravel(npc, quest)) {
                var choice = BiomeDestinations.choose(level, npc.getUUID(), active.origin(), quest);
                if (choice.ready()) {
                    if (choice.site() == null) state.clear(0);
                    else {
                        state.rememberDestination(choice.site().position());
                        BiomeDestinations.used(level, choice.site());
                    }
                }
            }
            return false;
        }

        if (state.canStartRound(day)) {
            BiomeDestinations.forget(npc.getUUID());
            var definitions = settings.quests().values().stream()
                .filter(q -> q.enabled() && q.allowsLoadout(npc.getTemplateId())).toList();
            if (definitions.isEmpty()) {
                state.beginRound(day, dimension, npc.blockPosition(), List.of());
                return false;
            }
            var place = QuestLocation.inspect(level, npc.blockPosition(), definitions);
            // A chunk load can leave neighboring structures/POIs temporarily incomplete.
            if (!place.complete()) return false;
            List<String> eligible = new ArrayList<>();
            for (var quest : definitions) if (quest.eligible(npc.getTemplateId(), place)) eligible.add(quest.id());
            state.beginRound(day, dimension, place.position(), eligible);
        }

        var round = state.round();
        if (round == null || !round.dimension().equals(dimension)) return false;
        if (state.pending().isEmpty()) {
            String picked = pick(npc, settings, state.candidates());
            if (picked == null) {
                state.beginRound(day, dimension, npc.blockPosition(), List.of());
                return false;
            }
            state.select(picked);
        }
        var quest = settings.quests().get(state.pending());
        if (quest == null || !quest.enabled() || !quest.allowsLoadout(npc.getTemplateId())) {
            state.rejectPending();
            return false;
        }
        if (isBiomeTravel(npc, quest)) {
            var choice = BiomeDestinations.choose(level, npc.getUUID(), round.origin(), quest);
            if (!choice.ready()) return false;
            if (choice.site() == null) {
                state.rejectPending();
                return false;
            }
            if (state.assign(quest.id(), dimension, round.origin(), now, choice.site().position()))
                BiomeDestinations.used(level, choice.site());
        } else {
            state.assign(quest.id(), dimension, round.origin(), now, null);
        }
        return false;
    }

    private static boolean isBiomeTravel(AutoGunOperator npc, QuestDefinition quest) {
        return quest.objective().type() == QuestDefinition.Type.BIOME && NpcTravel.questTravelEnabled(npc);
    }

    private static String pick(AutoGunOperator npc, QuestConfig.Settings settings, List<String> candidates) {
        int total = 0;
        for (String id : candidates) total += weight(npc, settings, id);
        if (total == 0) return null;
        int roll = npc.getRandom().nextInt(total);
        for (String id : candidates) {
            roll -= weight(npc, settings, id);
            if (roll < 0) return id;
        }
        return null;
    }

    private static int weight(AutoGunOperator npc, QuestConfig.Settings settings, String id) {
        var quest = settings.quests().get(id);
        return quest != null && quest.enabled() && quest.allowsLoadout(npc.getTemplateId()) ? quest.weight() : 0;
    }

    private static long day(ServerLevel level) {
        return Math.floorDiv(level.getServer().overworld().getDayTime(), 24_000L);
    }

    public static boolean assign(AutoGunOperator npc, String id, ServerLevel level) {
        var settings = QuestConfig.settings();
        var definition = settings.quests().get(id);
        if (!settings.enabled() || definition == null || !npc.isAlive() || MerchantConfig.isMerchant(npc)) return false;
        var place = QuestLocation.inspect(level, npc.blockPosition(), List.of(definition));
        var state = npc.getQuestState();
        if (!place.complete() || !definition.eligible(npc.getTemplateId(), place)
            || !state.assign(id, place, level.getServer().overworld().getGameTime())) return false;
        state.beginRound(day(level), place.dimension(), place.position(), List.of());
        BiomeDestinations.forget(npc.getUUID());
        return true;
    }
    public static long level(AutoGunOperator npc) {
        return QuestConfig.settings().progression().level(npc.getQuestState().xp());
    }
    public static void initializeLevel(AutoGunOperator npc) {
        var settings = QuestConfig.settings();
        long required = settings.progression().xpForLevel(settings.minSpawnLevel(npc.getTemplateId()));
        if (npc.getQuestState().xp() < required) addXp(npc, required - npc.getQuestState().xp());
    }
    public static void addXp(AutoGunOperator npc, long amount) {
        npc.getQuestState().addXp(amount); applyHealth(npc, true);
    }
    public static void applyHealth(AutoGunOperator npc, boolean grantNewCapacity) {
        var attribute = npc.getAttribute(Attributes.MAX_HEALTH);
        if (attribute == null) return;
        float oldMax = npc.getMaxHealth(), oldHealth = npc.getHealth();
        attribute.removeModifier(HEALTH_MODIFIER);
        var settings = QuestConfig.settings();
        double bonus = settings.progression().bonus(npc.getQuestState().xp(), attribute.getBaseValue());
        if (bonus > 0) attribute.addPermanentModifier(new AttributeModifier(HEALTH_MODIFIER, bonus, AttributeModifier.Operation.ADD_VALUE));
        float capacity = grantNewCapacity && npc.isAlive() ? Math.max(0, npc.getMaxHealth() - oldMax) : 0;
        npc.setHealth(Math.min(npc.getMaxHealth(), oldHealth + capacity));
        npc.getQuestState().appliedSettings(settings);
    }
    public static void load(AutoGunOperator npc, CompoundTag tag) {
        npc.getQuestState().load(tag);
        applyHealth(npc, false);
        // Health was read by LivingEntity before our modifier: restore its original saved value.
        if (tag.contains("Health", net.minecraft.nbt.Tag.TAG_ANY_NUMERIC))
            npc.setHealth(Math.min(npc.getMaxHealth(), Math.max(0, tag.getFloat("Health"))));
    }
    /** Future dialogue integration; missing topics return empty so the menu can use its own fallback. */
    public static QuestDefinition.Lines dialogueLines(AutoGunOperator npc) {
        var merchant = MerchantConfig.forNpc(npc);
        if (merchant != null)
            return new QuestDefinition.Lines(List.of(merchant.dialogue().text(Line.ACTIVITY)), List.of());
        var active = npc.getQuestState().active();
        var quest = active == null ? null : QuestConfig.settings().quests().get(active.id());
        return quest == null || !quest.enabled() ? QuestDefinition.Lines.EMPTY : quest.dialogues().forLoadout(npc.getTemplateId());
    }
}
