package mod.cdv.tnpc.travel;

import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mod.cdv.tnpc.quest.QuestDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import org.jetbrains.annotations.Nullable;

/** Resolves biome objectives without generating terrain or blocking every NPC tick on a locate. */
public final class BiomeDestinations {
    private static final int REUSE_RADIUS = 1_000;
    private static final int LOCATE_INTERVAL = 20;
    public record Site(String dimension, String biome, BlockPos position) {}
    public record Choice(boolean ready, @Nullable Site site) {}
    private static final Choice WAITING = new Choice(false, null);
    private record Search(String dimension, BlockPos origin, String questId, Set<String> targets, Set<String> excluded) {}
    private record Answer(Search search, @Nullable Site site) {}
    private static final Map<UUID, Search> waiting = new LinkedHashMap<>();
    private static final Map<UUID, Answer> answers = new HashMap<>();

    private BiomeDestinations() {}

    public static Choice choose(ServerLevel level, UUID npc, BlockPos origin, QuestDefinition quest) {
        var cache = BiomeDestinationCache.get(level.getServer());
        var search = new Search(level.dimension().location().toString(), origin.immutable(), quest.id(),
            quest.objective().targets(), quest.objective().exclusions().excludedBiomes());
        Site remembered = cached(level, search, quest, cache);
        if (remembered != null) {
            forget(npc);
            return new Choice(true, remembered);
        }

        Answer answer = answers.remove(npc);
        if (answer != null && search.equals(answer.search())) {
            Site found = answer.site();
            return new Choice(true, found != null && allowed(level, search, quest, found) ? found : null);
        }
        waiting.put(npc, search);
        return WAITING;
    }

    public static void used(ServerLevel level, Site site) {
        BiomeDestinationCache.get(level.getServer()).used(site);
    }

    public static void forget(UUID npc) {
        waiting.remove(npc);
        answers.remove(npc);
    }

    static void reset() {
        waiting.clear();
        answers.clear();
    }

    static void tick(MinecraftServer server) {
        if (waiting.isEmpty() || server.overworld().getGameTime() % LOCATE_INTERVAL != 0) return;
        var next = waiting.entrySet().iterator().next();
        UUID npc = next.getKey();
        Search search = next.getValue();
        waiting.remove(npc);
        var dim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(search.dimension()));
        ServerLevel level = server.getLevel(dim);
        if (level == null || level.getEntity(npc) == null) return;
        var quest = mod.cdv.tnpc.quest.QuestConfig.settings().quests().get(search.questId());
        if (quest == null || !quest.enabled()) return;
        var cache = BiomeDestinationCache.get(server);
        Site site = cached(level, search, quest, cache);
        if (site != null) {
            answers.put(npc, new Answer(search, site));
            return;
        }
        try {
            // Bound the vanilla biome search by the furthest possible matching
            // biome. Raise the sampling step for ranges larger than the presets.
            int radius = (int)Math.ceil(level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes().stream()
                .filter(biome -> matches(search, biome))
                .mapToDouble(biome -> BiomeTravelConfig.range(biome.unwrapKey().orElseThrow().location().toString(),
                    BiomeTravelConfig.tags(biome)).maximum()).max().orElse(0));
            int step = Math.max(32, (radius + 218) / 219);
            var hit = level.findClosestBiome3d(biome -> matches(search, biome), search.origin(), radius, step, 64);
            if (hit != null) {
                var id = hit.getSecond().unwrapKey().orElseThrow().location().toString();
                var pos = hit.getFirst();
                if (level.getWorldBorder().isWithinBounds(pos)) {
                    site = new Site(search.dimension(), id, pos.immutable());
                    cache.remember(site);
                }
            }
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not locate a biome for NPC quest {}", search.questId(), failure);
        }
        answers.put(npc, new Answer(search, site));
    }

    @Nullable
    private static Site cached(ServerLevel level, Search search, QuestDefinition quest, BiomeDestinationCache cache) {
        return cache.first(site -> site.dimension().equals(search.dimension())
            && QuestDefinition.horizontalDistanceSqr(search.origin(), site.position()) <= REUSE_RADIUS * REUSE_RADIUS
            && allowed(level, search, quest, site));
    }

    private static boolean allowed(ServerLevel level, Search search, QuestDefinition quest, Site site) {
        var key = ResourceKey.create(Registries.BIOME, ResourceLocation.parse(site.biome()));
        var holder = level.registryAccess().registryOrThrow(Registries.BIOME).getHolder(key);
        if (holder.isEmpty() || !matches(search, holder.get()) || !level.getWorldBorder().isWithinBounds(site.position())) return false;
        return quest.distanceAllowed(site.biome(), BiomeTravelConfig.tags(holder.get()),
            QuestDefinition.horizontalDistanceSqr(search.origin(), site.position()));
    }

    private static boolean matches(Search search, Holder<Biome> biome) {
        var key = biome.unwrapKey();
        if (key.isEmpty()) return false;
        String id = key.get().location().toString();
        Set<String> tags = BiomeTravelConfig.tags(biome);
        return QuestDefinition.biomeMatches(search.targets(), id, tags)
            && !QuestDefinition.biomeMatches(search.excluded(), id, tags);
    }
}
