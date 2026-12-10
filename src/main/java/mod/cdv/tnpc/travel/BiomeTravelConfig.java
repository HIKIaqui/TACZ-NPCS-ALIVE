package mod.cdv.tnpc.travel;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/** Seed defaults for installed biomes without replacing values edited by the server owner. */
public final class BiomeTravelConfig {
    private static final String DEFAULT_MIN = "defaultMinTravelDistance";
    private static final String DEFAULT_MAX = "defaultMaxTravelDistance";
    private static final String OVERRIDES = "travelDistancesByBiome";
    private static final Map<String, Integer> RARE_BIOMES = Map.of(
        "#minecraft:is_jungle", 7000, "#minecraft:is_badlands", 7000,
        "minecraft:dark_forest", 7000, "minecraft:ice_spikes", 7000);
    public record Range(double minimum, double maximum) {
        public boolean includesSqr(double distanceSqr) {
            return distanceSqr >= minimum * minimum && distanceSqr <= maximum * maximum;
        }
    }
    private record Override(Double minimum, Double maximum) {}
    private record Settings(Range fallback, Map<String, Override> overrides) {}
    private static Settings current = new Settings(new Range(50, 1000), Map.of());

    private BiomeTravelConfig() {}

    public static boolean load(MinecraftServer server) {
        var path = server.getServerDirectory().resolve("config/tacznpc_travel_biomes.json");
        try {
            boolean changed = !Files.exists(path);
            JsonObject json = changed ? new JsonObject() : JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!json.has(DEFAULT_MIN)) {
                json.addProperty(DEFAULT_MIN, 50);
                changed = true;
            }
            if (!json.has(DEFAULT_MAX)) {
                json.addProperty(DEFAULT_MAX, 1000);
                changed = true;
            }
            if (!json.has(OVERRIDES)) {
                json.add(OVERRIDES, new JsonObject());
                changed = true;
            }
            var entries = json.getAsJsonObject(OVERRIDES);
            var registry = server.registryAccess().registryOrThrow(Registries.BIOME);
            for (var preset : new java.util.TreeMap<>(RARE_BIOMES).entrySet()) {
                String rule = preset.getKey();
                boolean installed = rule.startsWith("#")
                    ? registry.getTag(TagKey.create(Registries.BIOME, ResourceLocation.parse(rule.substring(1)))).isPresent()
                    : registry.containsKey(ResourceLocation.parse(rule));
                if (installed && !entries.has(rule)) {
                    JsonObject values = new JsonObject();
                    values.addProperty("max", preset.getValue());
                    entries.add(rule, values);
                    changed = true;
                }
            }
            for (ResourceLocation biome : new TreeSet<>(registry.keySet())) {
                if ("minecraft".equals(biome.getNamespace()) && !entries.has(biome.toString())) {
                    entries.add(biome.toString(), JsonNull.INSTANCE);
                    changed = true;
                }
            }
            var parsed = parse(json);
            if (changed) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(json) + "\n");
            }
            current = parsed;
            return true;
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not load travel biome settings from {}; keeping previous settings", path, failure);
            return false;
        }
    }

    private static Settings parse(JsonObject json) {
        Range fallback = checkedRange(distance(json.get(DEFAULT_MIN)), distance(json.get(DEFAULT_MAX)));
        Map<String, Override> overrides = new LinkedHashMap<>();
        for (var entry : json.getAsJsonObject(OVERRIDES).entrySet()) {
            String selector = entry.getKey();
            String id = selector.startsWith("#") ? selector.substring(1) : selector;
            if (!id.contains(":") || ResourceLocation.tryParse(id) == null)
                throw new IllegalArgumentException("Invalid biome ID or tag " + selector);
            if (entry.getValue().isJsonNull()) continue;
            JsonObject values = entry.getValue().getAsJsonObject();
            if (values.keySet().stream().anyMatch(name -> !name.equals("min") && !name.equals("max")))
                throw new IllegalArgumentException("Unknown distance field for " + selector);
            Double minimum = values.has("min") ? distance(values.get("min")) : null;
            Double maximum = values.has("max") ? distance(values.get("max")) : null;
            if (minimum != null && maximum != null) checkedRange(minimum, maximum);
            overrides.put(selector, new Override(minimum, maximum));
        }
        return new Settings(fallback, Collections.unmodifiableMap(overrides));
    }

    private static double distance(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected a numeric biome distance");
        double distance = value.getAsDouble();
        if (!Double.isFinite(distance) || distance < 0 || distance > 1_000_000)
            throw new IllegalArgumentException("Biome distance out of range");
        return distance;
    }

    private static Range checkedRange(double minimum, double maximum) {
        if (minimum > maximum) throw new IllegalArgumentException("Minimum biome distance exceeds maximum");
        return new Range(minimum, maximum);
    }

    public static Range range(String biome, Set<String> tags) {
        Override exact = current.overrides().get(biome);
        Double min = exact == null ? null : exact.minimum(), max = exact == null ? null : exact.maximum();
        for (var rule : current.overrides().entrySet()) {
            if (min != null && max != null) break;
            if (!tags.contains(rule.getKey())) continue;
            if (min == null) min = rule.getValue().minimum();
            if (max == null) max = rule.getValue().maximum();
        }
        return new Range(min == null ? current.fallback().minimum() : min,
            max == null ? current.fallback().maximum() : max);
    }

    public static Set<String> tags(Holder<Biome> biome) {
        return biome.tags().map(tag -> "#" + tag.location()).collect(Collectors.toUnmodifiableSet());
    }
}
