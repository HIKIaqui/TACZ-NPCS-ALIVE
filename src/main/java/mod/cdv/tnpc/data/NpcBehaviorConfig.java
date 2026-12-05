package mod.cdv.tnpc.data;

import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;

/** Reloadable defaults and optional overrides keyed by the existing loadout ID. */
public final class NpcBehaviorConfig {
    private static final Logger LOGGER = LogUtils.getLogger();

    public record RestSettings(boolean enabled, Set<ResourceLocation> poiTypes, int searchRadius,
        int searchIntervalTicks, double chance, int minDurationTicks, int maxDurationTicks,
        int minCooldownTicks, int maxCooldownTicks, int travelTimeoutTicks, double speed,
        double socialRadius, RestMaintenanceSettings maintenance, RestConversationSettings conversation) {}

    public record RestMaintenanceSettings(int checkIntervalTicks, boolean reloadWeapons, boolean eatFood,
        double eatAtFullHealthChance, double nutritionHealingMultiplier) {}
    public record RestConversationSettings(boolean enabled, int minIntervalTicks, int maxIntervalTicks, double particleChance) {}

    public record PerceptionSettings(boolean enabled, double calmRange, double restingRange,
        double alertRange, int alertDurationTicks, double allyAlertRadius) {}

    public record VisionSettings(boolean players, boolean followers, double coneDegrees,
        double coneCosine, double suspicionRadius) {
        public double suspicionRadiusSqr() { return suspicionRadius * suspicionRadius; }
    }
    public record SearchSettings(int durationTicks, int radius, double speed, int lookTicksPerDirection) {}
    public record AllyAlertSettings(double secondsPerBlock, boolean reportReacquisition, boolean transferOnHitKill) {}
    public record MinorRetaliationSettings(boolean enabled, double maxDamage, double oneSwingMaxDamage,
        int locateTicks, int attemptTicks, int swingIntervalTicks) {}
    public enum CombatAiType { SEEKER, HESITANT, TACTICAL_SEEKER }

    public record CombatAwarenessSettings(VisionSettings vision, SearchSettings search,
        AllyAlertSettings allyAlert, MinorRetaliationSettings minorRetaliation,
        CombatAiType combatAiType, int retreatDistance, int tacticalMaxWaitTicks) {}

    private static final CombatAwarenessSettings BUILTIN_AWARENESS = new CombatAwarenessSettings(
        new VisionSettings(true, true, 120, 0.5, 10), new SearchSettings(200, 6, 1.35, 6),
        new AllyAlertSettings(0.3, true, true), new MinorRetaliationSettings(true, 5, 2.5, 100, 100, 12),
        CombatAiType.SEEKER, 10, 160);

    public record CampfireSettings(boolean useAsRestPoi, boolean canCreate, boolean canLight,
        int creationCooldownTicks, int buildDurationTicks, int igniteDurationTicks, boolean requireSky) {}
    public record CampfireWorldSettings(boolean extinguishAfterTime, int timeToExtinguish, int maxResters, int minSpacing) {}

    public record DamageEscapeSettings(boolean enabled, boolean reactToAllies, int durationTicks,
        int searchRadius, double minDistance, double speed, int repathIntervalTicks) {}
    private static final DamageEscapeSettings BUILTIN_ESCAPE = new DamageEscapeSettings(true, true, 100, 12, 4, 1.3, 20);

    private record Snapshot(RestSettings defaults, Map<String, RestSettings> loadouts,
        PerceptionSettings perception, Map<String, PerceptionSettings> perceptionLoadouts,
        CampfireSettings campfire, Map<String, CampfireSettings> campfireLoadouts, CampfireWorldSettings campfires, DamageEscapeSettings escape, Map<String, DamageEscapeSettings> escapeLoadouts,
        CombatSettings.Profile combat, Map<String, CombatSettings.Profile> combatLoadouts,
        CombatAwarenessSettings awareness, Map<String, CombatAwarenessSettings> awarenessLoadouts) {}
    private static final RestSettings BUILTIN = new RestSettings(true,
        Set.of(ResourceLocation.withDefaultNamespace("meeting")), 24, 100, 0.5,
        200, 600, 600, 1800, 200, 1.0, 6.0,
        new RestMaintenanceSettings(100, true, true, 0.02, 1.0), new RestConversationSettings(true, 50, 120, 0.2));
    private static final PerceptionSettings BUILTIN_PERCEPTION = new PerceptionSettings(true, 16, 6, 48, 600, 12);
    private static final CampfireSettings BUILTIN_CAMPFIRE = new CampfireSettings(true, true, true, 2400, 60, 40, true);
    private static final CampfireWorldSettings BUILTIN_CAMPFIRES = new CampfireWorldSettings(true, 6000, 4, 12);
    private static final Snapshot SEED = new Snapshot(BUILTIN, Map.of(), BUILTIN_PERCEPTION, Map.of(), BUILTIN_CAMPFIRE, Map.of(), BUILTIN_CAMPFIRES, BUILTIN_ESCAPE, Map.of(), CombatSettings.DEFAULTS, Map.of(), BUILTIN_AWARENESS, Map.of());
    private static final Snapshot DEFAULTS = readSnapshot(JsonParser.parseString(DefaultConfigJson.BEHAVIOR).getAsJsonObject(), SEED);
    private static volatile Snapshot current = DEFAULTS;

    private NpcBehaviorConfig() {}

    public static RestSettings restFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.loadouts().getOrDefault(loadout, snapshot.defaults());
    }

    public static PerceptionSettings perceptionFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.perceptionLoadouts().getOrDefault(loadout, snapshot.perception());
    }

    public static CampfireSettings campfireFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.campfireLoadouts().getOrDefault(loadout, snapshot.campfire());
    }
    public static DamageEscapeSettings damageEscapeFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.escapeLoadouts().getOrDefault(loadout, snapshot.escape());
    }
    public static CampfireWorldSettings campfires() { return current.campfires(); }
    public static CombatSettings.Profile combatFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.combatLoadouts().getOrDefault(loadout, snapshot.combat());
    }

    public static CombatAwarenessSettings combatAwarenessFor(String loadout) {
        Snapshot snapshot = current;
        return snapshot.awarenessLoadouts().getOrDefault(loadout, snapshot.awareness());
    }

    /** A malformed reload keeps the last successfully loaded settings. */
    public static boolean load(MinecraftServer server) {
        return loadFile(server.getServerDirectory().resolve("config/tacznpc_behavior.json"));
    }

    public static boolean loadFile(Path path) {
        try {
            Files.createDirectories(path.getParent());
            if (Files.notExists(path)) Files.writeString(path, DefaultConfigJson.BEHAVIOR);
            current = readSnapshot(JsonParser.parseString(Files.readString(path)).getAsJsonObject(), DEFAULTS);
            LOGGER.info("NPC behavior loaded from {}", path);
            return true;
        } catch (IOException | RuntimeException exception) {
            LOGGER.error("Could not load {}. Keeping previous NPC behavior settings.", path, exception);
            return false;
        }
    }

    private static Snapshot readSnapshot(JsonObject root, Snapshot fallback) {
        RestSettings defaults = readRest(section(root, "rest"), fallback.defaults());
        PerceptionSettings perception = readPerception(section(root, "perception"), fallback.perception());
        CampfireSettings campfire = readCampfire(section(root, "campfire"), fallback.campfire());
        CampfireWorldSettings campfires = readCampfireWorld(section(root, "campfires"), fallback.campfires());
        DamageEscapeSettings escape = readEscape(section(root, "damageEscape"), fallback.escape());
        CombatSettings.Profile combat = CombatSettings.parse(section(root, "combat"), fallback.combat());
        CombatAwarenessSettings awareness = readCombatAwareness(section(root, "combatAwareness"), fallback.awareness());
        Map<String, CombatAwarenessSettings> awarenessLoadouts = new HashMap<>(fallback.awarenessLoadouts());
        Map<String, CombatSettings.Profile> combatLoadouts = new HashMap<>(fallback.combatLoadouts());
        Map<String, DamageEscapeSettings> escapeLoadouts = new HashMap<>(fallback.escapeLoadouts());
        Map<String, CampfireSettings> campfireLoadouts = new HashMap<>(fallback.campfireLoadouts());
        Map<String, RestSettings> loadouts = new HashMap<>(fallback.loadouts());
        Map<String, PerceptionSettings> perceptionLoadouts = new HashMap<>(fallback.perceptionLoadouts());
        if (root.has("loadouts")) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("loadouts").entrySet()) {
                JsonObject profile = entry.getValue().getAsJsonObject();
                awarenessLoadouts.put(entry.getKey(),
                    readCombatAwareness(section(profile, "combatAwareness"), awareness));
                combatLoadouts.put(entry.getKey(), CombatSettings.parse(section(profile, "combat"), combat));
                escapeLoadouts.put(entry.getKey(), readEscape(section(profile, "damageEscape"), escape));
                loadouts.put(entry.getKey(), readRest(section(profile, "rest"), defaults));
                campfireLoadouts.put(entry.getKey(), readCampfire(section(profile, "campfire"), campfire));
                perceptionLoadouts.put(entry.getKey(), readPerception(section(profile, "perception"), perception));
            }
        }
        return new Snapshot(defaults, Map.copyOf(loadouts), perception, Map.copyOf(perceptionLoadouts), campfire, Map.copyOf(campfireLoadouts), campfires, escape, Map.copyOf(escapeLoadouts), combat, Map.copyOf(combatLoadouts), awareness, Map.copyOf(awarenessLoadouts));
    }

    private static CombatAwarenessSettings readCombatAwareness(JsonObject root, CombatAwarenessSettings fallback) {
        var visionJson = section(root, "vision");
        var visionDefaults = fallback.vision();
        double angle = number(visionJson, "coneDegrees", visionDefaults.coneDegrees());
        double suspicionRadius = number(visionJson, "suspicionRadius", visionDefaults.suspicionRadius());
        if (!(angle > 0 && angle <= 360) || !(suspicionRadius >= 0 && suspicionRadius <= 128))
            throw new IllegalArgumentException("Invalid combatAwareness.vision ranges");
        var vision = new VisionSettings(bool(visionJson, "players", visionDefaults.players()),
            bool(visionJson, "followers", visionDefaults.followers()), angle, Math.cos(Math.toRadians(angle / 2)), suspicionRadius);

        var searchJson = section(root, "search");
        var searchDefaults = fallback.search();
        var search = new SearchSettings(integer(searchJson, "durationTicks", searchDefaults.durationTicks()),
            integer(searchJson, "radius", searchDefaults.radius()), number(searchJson, "speed", searchDefaults.speed()),
            integer(searchJson, "lookTicksPerDirection", searchDefaults.lookTicksPerDirection()));
        if (search.durationTicks() < 0 || search.durationTicks() > 72000 || search.radius() < 0 || search.radius() > 32
            || !(search.speed() > 0 && search.speed() <= 4) || !validDuration(search.lookTicksPerDirection()))
            throw new IllegalArgumentException("Invalid combatAwareness.search settings: " + search);

        var alertJson = section(root, "allyAlert");
        var alertDefaults = fallback.allyAlert();
        var allyAlert = new AllyAlertSettings(number(alertJson, "secondsPerBlock", alertDefaults.secondsPerBlock()),
            bool(alertJson, "reportReacquisition", alertDefaults.reportReacquisition()),
            bool(alertJson, "transferOnHitKill", alertDefaults.transferOnHitKill()));
        if (!(allyAlert.secondsPerBlock() >= 0 && allyAlert.secondsPerBlock() <= 60))
            throw new IllegalArgumentException("Invalid combatAwareness.allyAlert.secondsPerBlock");

        var retaliationJson = section(root, "minorRetaliation");
        var retaliationDefaults = fallback.minorRetaliation();
        var retaliation = new MinorRetaliationSettings(bool(retaliationJson, "enabled", retaliationDefaults.enabled()),
            number(retaliationJson, "maxDamage", retaliationDefaults.maxDamage()),
            number(retaliationJson, "oneSwingMaxDamage", retaliationDefaults.oneSwingMaxDamage()),
            integer(retaliationJson, "locateTicks", retaliationDefaults.locateTicks()),
            integer(retaliationJson, "attemptTicks", retaliationDefaults.attemptTicks()),
            integer(retaliationJson, "swingIntervalTicks", retaliationDefaults.swingIntervalTicks()));
        if (!Double.isFinite(retaliation.maxDamage()) || retaliation.maxDamage() < 0
            || !Double.isFinite(retaliation.oneSwingMaxDamage()) || retaliation.oneSwingMaxDamage() < 0
            || !validDuration(retaliation.locateTicks()) || !validDuration(retaliation.attemptTicks())
            || !validDuration(retaliation.swingIntervalTicks()))
            throw new IllegalArgumentException("Invalid combatAwareness.minorRetaliation settings: " + retaliation);
        CombatAiType type = root.has("combatAiType") ? switch (root.get("combatAiType").getAsString()) {
            case "seeker" -> CombatAiType.SEEKER;
            case "hesitant" -> CombatAiType.HESITANT;
            case "tactical_seeker" -> CombatAiType.TACTICAL_SEEKER;
            default -> throw new IllegalArgumentException("Unknown combatAwareness.combatAiType");
        } : fallback.combatAiType();
        int retreatDistance = integer(root, "retreatDistance", fallback.retreatDistance());
        int tacticalMaxWaitTicks = integer(root, "tacticalMaxWaitTicks", fallback.tacticalMaxWaitTicks());
        if (retreatDistance < 2 || retreatDistance > 24 || !validDuration(tacticalMaxWaitTicks))
            throw new IllegalArgumentException("Invalid retreat distance or tactical wait time");
        return new CombatAwarenessSettings(vision, search, allyAlert, retaliation, type, retreatDistance, tacticalMaxWaitTicks);
    }

    private static JsonObject section(JsonObject root, String name) {
        return root.has(name) ? root.getAsJsonObject(name) : new JsonObject();
    }

    private static boolean validDuration(int ticks) {
        return ticks > 0 && ticks <= 72000;
    }

    private static DamageEscapeSettings readEscape(JsonObject o, DamageEscapeSettings fallback) {
        DamageEscapeSettings settings = new DamageEscapeSettings(bool(o, "enabled", fallback.enabled()),
            bool(o, "reactToAllies", fallback.reactToAllies()), integer(o, "durationTicks", fallback.durationTicks()),
            integer(o, "searchRadius", fallback.searchRadius()), number(o, "minDistance", fallback.minDistance()),
            number(o, "speed", fallback.speed()), integer(o, "repathIntervalTicks", fallback.repathIntervalTicks()));
        if (settings.durationTicks() < 20 || settings.durationTicks() > 1200
            || settings.searchRadius() < 4 || settings.searchRadius() > 32
            || !Double.isFinite(settings.minDistance()) || settings.minDistance() < 1 || settings.minDistance() > settings.searchRadius()
            || !Double.isFinite(settings.speed()) || settings.speed() <= 0 || settings.speed() > 4
            || settings.repathIntervalTicks() < 5 || settings.repathIntervalTicks() > 100)
            throw new IllegalArgumentException("Invalid damage escape settings: " + settings);
        return settings;
    }

    private static boolean bool(JsonObject o, String key, boolean fallback) {
        return o.has(key) ? o.get(key).getAsBoolean() : fallback;
    }
    private static CampfireSettings readCampfire(JsonObject o, CampfireSettings fallback) {
        CampfireSettings settings = new CampfireSettings(bool(o, "useAsRestPoi", fallback.useAsRestPoi()),
            bool(o, "canCreate", fallback.canCreate()), bool(o, "canLight", fallback.canLight()),
            integer(o, "creationCooldownTicks", fallback.creationCooldownTicks()),
            integer(o, "buildDurationTicks", fallback.buildDurationTicks()),
            integer(o, "igniteDurationTicks", fallback.igniteDurationTicks()), bool(o, "requireSky", fallback.requireSky()));
        if (settings.creationCooldownTicks() < 20 || settings.creationCooldownTicks() > 1728000
            || settings.buildDurationTicks() < 1 || settings.buildDurationTicks() > 1200
            || settings.igniteDurationTicks() < 1 || settings.igniteDurationTicks() > 1200)
            throw new IllegalArgumentException("Invalid campfire capability settings: " + settings);
        return settings;
    }
    private static CampfireWorldSettings readCampfireWorld(JsonObject o, CampfireWorldSettings fallback) {
        CampfireWorldSettings settings = new CampfireWorldSettings(
            bool(o, "CampfiresExtinguishAfterTime", fallback.extinguishAfterTime()),
            integer(o, "CampfiresTimeToExtinguish", fallback.timeToExtinguish()),
            integer(o, "maxResters", fallback.maxResters()), integer(o, "minSpacing", fallback.minSpacing()));
        if (settings.timeToExtinguish() < 20 || settings.timeToExtinguish() > 1728000
            || settings.maxResters() < 1 || settings.maxResters() > 12 || settings.minSpacing() < 4 || settings.minSpacing() > 64)
            throw new IllegalArgumentException("Invalid global campfire settings: " + settings);
        return settings;
    }

    private static PerceptionSettings readPerception(JsonObject o, PerceptionSettings fallback) {
        PerceptionSettings settings = new PerceptionSettings(
            o.has("enabled") ? o.get("enabled").getAsBoolean() : fallback.enabled(),
            number(o, "calmRange", fallback.calmRange()), number(o, "restingRange", fallback.restingRange()),
            number(o, "alertRange", fallback.alertRange()), integer(o, "alertDurationTicks", fallback.alertDurationTicks()),
            number(o, "allyAlertRadius", fallback.allyAlertRadius()));
        if (!Double.isFinite(settings.restingRange()) || settings.restingRange() < 1
            || !Double.isFinite(settings.calmRange()) || settings.calmRange() < settings.restingRange()
            || !Double.isFinite(settings.alertRange()) || settings.alertRange() < settings.calmRange() || settings.alertRange() > 128
            || settings.alertDurationTicks() < 20 || settings.alertDurationTicks() > 72000
            || !Double.isFinite(settings.allyAlertRadius()) || settings.allyAlertRadius() < 0 || settings.allyAlertRadius() > 48)
            throw new IllegalArgumentException("Invalid perception settings: " + settings);
        return settings;
    }

    private static RestSettings readRest(JsonObject o, RestSettings fallback) {
        Set<ResourceLocation> poiTypes = fallback.poiTypes();
        if (o.has("poiTypes")) {
            JsonArray ids = o.getAsJsonArray("poiTypes");
            poiTypes = ids.asList().stream().map(e -> ResourceLocation.parse(e.getAsString())).collect(Collectors.toUnmodifiableSet());
        }
        RestSettings settings = new RestSettings(
            o.has("enabled") ? o.get("enabled").getAsBoolean() : fallback.enabled(), poiTypes,
            integer(o, "searchRadius", fallback.searchRadius()),
            integer(o, "searchIntervalTicks", fallback.searchIntervalTicks()),
            number(o, "chance", fallback.chance()),
            integer(o, "minDurationTicks", fallback.minDurationTicks()),
            integer(o, "maxDurationTicks", fallback.maxDurationTicks()),
            integer(o, "minCooldownTicks", fallback.minCooldownTicks()),
            integer(o, "maxCooldownTicks", fallback.maxCooldownTicks()),
            integer(o, "travelTimeoutTicks", fallback.travelTimeoutTicks()),
            number(o, "speed", fallback.speed()),
            number(o, "socialRadius", fallback.socialRadius()),
            readRestMaintenance(section(o, "maintenance"), fallback.maintenance()),
            readRestConversation(section(o, "conversation"), fallback.conversation()));
        if (settings.searchRadius() < 1 || settings.searchRadius() > 64
            || settings.searchIntervalTicks() < 20 || settings.searchIntervalTicks() > 72000
            || !Double.isFinite(settings.chance()) || settings.chance() < 0 || settings.chance() > 1
            || settings.minDurationTicks() < 1 || settings.maxDurationTicks() < settings.minDurationTicks() || settings.maxDurationTicks() > 72000
            || settings.minCooldownTicks() < 20 || settings.maxCooldownTicks() < settings.minCooldownTicks() || settings.maxCooldownTicks() > 72000
            || settings.travelTimeoutTicks() < 20 || settings.travelTimeoutTicks() > 72000
            || !Double.isFinite(settings.speed()) || settings.speed() <= 0 || settings.speed() > 4
            || !Double.isFinite(settings.socialRadius()) || settings.socialRadius() < 0 || settings.socialRadius() > 24) {
            throw new IllegalArgumentException("Invalid rest settings: " + settings);
        }
        return settings;
    }

    private static RestMaintenanceSettings readRestMaintenance(JsonObject json, RestMaintenanceSettings fallback) {
        var settings = new RestMaintenanceSettings(integer(json, "checkIntervalTicks", fallback.checkIntervalTicks()),
            bool(json, "reloadWeapons", fallback.reloadWeapons()), bool(json, "eatFood", fallback.eatFood()),
            number(json, "eatAtFullHealthChance", fallback.eatAtFullHealthChance()),
            number(json, "nutritionHealingMultiplier", fallback.nutritionHealingMultiplier()));
        if (!validDuration(settings.checkIntervalTicks())
            || !(settings.eatAtFullHealthChance() >= 0 && settings.eatAtFullHealthChance() <= 1)
            || !Double.isFinite(settings.nutritionHealingMultiplier()) || settings.nutritionHealingMultiplier() < 0) {
            throw new IllegalArgumentException("Invalid rest.maintenance settings: " + settings);
        }
        return settings;
    }

    private static RestConversationSettings readRestConversation(JsonObject json, RestConversationSettings fallback) {
        var settings = new RestConversationSettings(bool(json, "enabled", fallback.enabled()),
            integer(json, "minIntervalTicks", fallback.minIntervalTicks()),
            integer(json, "maxIntervalTicks", fallback.maxIntervalTicks()),
            number(json, "particleChance", fallback.particleChance()));
        if (!validDuration(settings.minIntervalTicks()) || !validDuration(settings.maxIntervalTicks())
            || settings.maxIntervalTicks() < settings.minIntervalTicks()
            || !(settings.particleChance() >= 0 && settings.particleChance() <= 1)) {
            throw new IllegalArgumentException("Invalid rest.conversation settings: " + settings);
        }
        return settings;
    }

    private static int integer(JsonObject o, String key, int fallback) {
        if (!o.has(key)) return fallback;
        // Reject fractions instead of silently truncating a typo.
        return o.get(key).getAsBigDecimal().intValueExact();
    }

    private static double number(JsonObject o, String key, double fallback) {
        return o.has(key) ? o.get(key).getAsDouble() : fallback;
    }
}
