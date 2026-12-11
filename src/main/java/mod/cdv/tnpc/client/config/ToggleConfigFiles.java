package mod.cdv.tnpc.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import mod.cdv.tnpc.data.CombatSettings;
import mod.cdv.tnpc.data.DefaultConfigJson;
import mod.cdv.tnpc.data.NpcRelations;
import mod.cdv.tnpc.inventory.CommerceSettings;
import mod.cdv.tnpc.reputation.ReputationConfig;
import org.jetbrains.annotations.Nullable;

final class ToggleConfigFiles {
    static final List<String> WEAPON_MODIFIERS = List.of("combat", "weaponModifiers");
    private static final List<String> MODIFIER_FIELDS = List.of("aimDistancePercent", "baseAimErrorDegreesPercent",
        "accuracyByDistancePercent", "shotIntervalTicksPercent", "burstShotsPercent", "burstPauseTicksPercent");

    private static final Gson GSON = new GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create();

    enum Section {
        BEHAVIOR("behavior", DefaultConfigJson.BEHAVIOR, ""),
        INVENTORY("inventory", DefaultConfigJson.INVENTORY, "defaults"),
        OFFLINE_ACTIONS("offline_actions", DefaultConfigJson.OFFLINE_ACTIONS, ""),
        REQUESTS("requests", DefaultConfigJson.REQUESTS, "defaults"),
        QUESTS("quests", DefaultConfigJson.QUESTS, null),
        TRAVEL("travel", DefaultConfigJson.TRAVEL, null),
        REPUTATION("reputation", DefaultConfigJson.REPUTATION, null),
        DIALOGUE("dialogue", DefaultConfigJson.DIALOGUE, null),
        GREETINGS("greetings", DefaultConfigJson.REPUTATION_GREETINGS, null);

        final String id;
        final String fileName;
        final JsonObject defaults;
        final List<Option> options;

        Section(String id, String defaults, @Nullable String globalRoot) {
            this.id = id;
            this.fileName = "tacznpc_" + id + ".json";
            this.defaults = JsonParser.parseString(defaults).getAsJsonObject();
            var list = new ArrayList<Option>();
            collect(this, this.defaults, List.of(), globalRoot, list);
            this.options = List.copyOf(list);
        }
    }

    record Option(Section section, List<String> globalPath, @Nullable List<String> loadoutPath, JsonPrimitive defaultValue) {
        String key() { return String.join(".", globalPath); }
        String labelKey() {
            String name = isGunModifier() ? "combat.weaponModifiers." + globalPath.getLast() : key();
            return "tacznpcs.config.option." + section.id + "." + name;
        }

        boolean isGunModifier() {
            return section == Section.BEHAVIOR && globalPath.size() == 4
                && globalPath.subList(0, 2).equals(WEAPON_MODIFIERS);
        }

        List<String> group() {
            // Keep both endpoints of a numeric range together with its other combat settings.
            String leaf = globalPath.getLast();
            int depth = globalPath.size() > 1 && (leaf.equals("min") || leaf.equals("max")) ? 2 : 1;
            return globalPath.subList(0, globalPath.size() - depth);
        }
        boolean isBoolean() { return defaultValue.isBoolean(); }
        boolean isNumber() { return defaultValue.isNumber(); }

        List<String> choices() {
            return section == Section.BEHAVIOR && key().equals(ConfigOptionRules.AI_TYPE)
                ? ConfigOptionRules.AI_TYPES : List.of();
        }

        JsonPrimitive parse(String input, Path directory) {
            if (isNumber()) return ConfigOptionRules.number(section, globalPath, defaultValue).parse(input);
            return ConfigOptionRules.text(this, input, directory);
        }
    }

    record Selection(@Nullable JsonElement value, boolean mixed) {
        boolean inherited() { return value == null && !mixed; }
    }

    private record Address(Section section, List<String> path) {}
    private record Scope(Section section, @Nullable String faction) {}
    private record Write(Path path, Path staged, @Nullable byte[] previous) {}

    private final Path directory;
    private final Map<Section, JsonObject> original = new EnumMap<>(Section.class);
    private final Map<Address, JsonElement> edits = new HashMap<>();
    private final Set<Scope> resets = new HashSet<>();
    private final Map<String, List<String>> factions;

    ToggleConfigFiles(Path directory) throws IOException {
        this.directory = directory;
        factions = readFactions(directory);
        for (Section section : Section.values()) {
            var json = read(directory.resolve(section.fileName), section.defaults);
            checkOptionPaths(section, json);
            original.put(section, json);
        }
    }

    private void checkOptionPaths(Section section, JsonObject json) throws IOException {
        try {
            if (section == Section.BEHAVIOR) {
                checkModifierMap(json, WEAPON_MODIFIERS);
                for (var members : factions.values()) {
                    for (String loadout : members) {
                        checkModifierMap(json, appendAll(List.of("loadouts", loadout), WEAPON_MODIFIERS));
                    }
                }
            }
            for (var option : section.options) {
                field(json, option.globalPath());
                if (option.loadoutPath() == null) continue;
                for (List<String> members : factions.values()) {
                    for (String loadout : members) field(json, loadoutAddress(option, loadout).path());
                }
            }
        } catch (IllegalStateException error) {
            throw new IOException("Invalid settings object in " + section.fileName, error);
        }
    }

    private static void checkModifierMap(JsonObject json, List<String> path) {
        var map = field(json, path);
        if (map != null && !map.isJsonObject()) throw new IllegalStateException("Expected a weapon modifiers object");
    }

    List<String> factions() { return factions.keySet().stream().sorted().toList(); }
    boolean hasEdits() { return !edits.isEmpty() || !resets.isEmpty(); }

    boolean reset(Section section, @Nullable String faction) {
        var scope = new Scope(section, faction);
        edits.keySet().removeIf(address -> includes(scope, address));
        if (sameValue(scopeValues(scope, original.get(section)), scopeValues(scope, section.defaults))) {
            resets.remove(scope);
            return false;
        }
        resets.add(scope);
        return true;
    }

    private boolean includes(Scope scope, Address address) {
        if (address.section() != scope.section()) return false;
        var path = address.path();
        if (scope.faction() == null) return isGlobalKey(path.getFirst());
        return path.size() > 1 && path.getFirst().equals("loadouts")
            && factions.get(scope.faction()).contains(path.get(1));
    }

    private static boolean isGlobalKey(String key) {
        return !key.equals("loadouts") && !key.equals("factions");
    }

    private JsonObject scopeValues(Scope scope, JsonObject root) {
        var values = new JsonObject();
        if (scope.faction() == null) {
            for (var entry : root.entrySet()) {
                if (isGlobalKey(entry.getKey())) values.add(entry.getKey(), entry.getValue());
            }
        } else {
            var loadouts = root.getAsJsonObject("loadouts");
            if (loadouts != null) {
                for (String loadout : factions.get(scope.faction())) {
                    if (loadouts.has(loadout)) values.add(loadout, loadouts.get(loadout));
                }
            }
        }
        return values;
    }

    private void restoreDefaults(Scope scope, JsonObject root) {
        var defaults = scopeValues(scope, scope.section().defaults);
        if (scope.faction() == null) {
            root.keySet().removeIf(ToggleConfigFiles::isGlobalKey);
            defaults.entrySet().forEach(entry -> root.add(entry.getKey(), entry.getValue().deepCopy()));
            return;
        }

        var loadouts = root.getAsJsonObject("loadouts");
        if (loadouts == null) {
            if (!defaults.isEmpty()) root.add("loadouts", defaults.deepCopy());
            return;
        }
        for (String id : factions.get(scope.faction())) {
            if (defaults.has(id)) loadouts.add(id, defaults.get(id).deepCopy());
            else loadouts.remove(id);
        }
    }

    List<String> modifierGunIds(@Nullable String faction) {
        var ids = new TreeSet<String>();
        collectGunIds(ids, WEAPON_MODIFIERS);
        if (faction != null) {
            for (String loadout : factions.get(faction)) {
                collectGunIds(ids, appendAll(List.of("loadouts", loadout), WEAPON_MODIFIERS));
            }
        }
        return List.copyOf(ids);
    }

    private void collectGunIds(Set<String> ids, List<String> group) {
        var candidateIds = new HashSet<String>();
        var baseline = startingValue(new Address(Section.BEHAVIOR, group));
        if (baseline != null) candidateIds.addAll(baseline.getAsJsonObject().keySet());
        for (var address : edits.keySet()) {
            var path = address.path();
            if (address.section() == Section.BEHAVIOR && path.size() == group.size() + 1
                && path.subList(0, group.size()).equals(group)) candidateIds.add(path.getLast());
        }
        for (String id : candidateIds) {
            var value = current(new Address(Section.BEHAVIOR, appendAll(group, List.of(id))));
            if (value != null) ids.add(id);
        }
    }

    static List<Option> modifierOptions(String gunId) {
        return MODIFIER_FIELDS.stream().map(name -> {
            var path = appendAll(WEAPON_MODIFIERS, List.of(gunId, name));
            return new Option(Section.BEHAVIOR, path, path, new JsonPrimitive(100));
        }).toList();
    }

    static String parseGunId(String input) {
        String id = input.strip();
        if (!CombatSettings.isValidGunId(id)) throw new ConfigOptionRules.InvalidValue("gun_id");
        return id;
    }

    void addModifier(String gunId, @Nullable String faction) {
        for (var address : modifierAddresses(parseGunId(gunId), faction)) {
            if (current(address) == null) set(address, new JsonObject());
        }
    }

    boolean hasModifier(String gunId, @Nullable String faction) {
        return modifierAddresses(gunId, faction).stream().anyMatch(address -> current(address) != null);
    }

    void removeModifier(String gunId, @Nullable String faction) {
        for (var address : modifierAddresses(gunId, faction)) set(address, null);
    }

    private List<Address> modifierAddresses(String gunId, @Nullable String faction) {
        var path = appendAll(WEAPON_MODIFIERS, List.of(gunId));
        if (faction == null) return List.of(new Address(Section.BEHAVIOR, path));
        return factions.get(faction).stream()
            .map(loadout -> new Address(Section.BEHAVIOR, appendAll(List.of("loadouts", loadout), path)))
            .toList();
    }

    JsonElement global(Option option) {
        JsonElement value = optionValue(option, new Address(option.section(), option.globalPath()));
        if (value != null) return value;
        var shared = weaponDefaultPath(option);
        if (shared != null) {
            value = current(new Address(option.section(), shared));
            if (value != null) return value;
        }
        return builtIn(option);
    }

    Selection selection(Option option, @Nullable String faction) {
        if (faction == null) return new Selection(global(option), false);
        List<String> loadouts = factions.get(faction);
        JsonElement first = optionValue(option, loadoutAddress(option, loadouts.getFirst()));
        for (String loadout : loadouts) {
            if (!sameValue(first, optionValue(option, loadoutAddress(option, loadout)))) return new Selection(null, true);
        }
        return new Selection(first, false);
    }

    Selection inherited(Option option, String faction) {
        // Per-weapon settings can inherit a common value from their own loadout.
        var shared = weaponDefaultPath(option);
        var inherited = global(option);
        if (shared == null) return new Selection(inherited, false);

        JsonElement first = null;
        for (String loadout : factions.get(faction)) {
            var value = current(new Address(option.section(), appendAll(List.of("loadouts", loadout), shared)));
            if (value == null) value = inherited;
            if (first != null && !sameValue(first, value)) return new Selection(null, true);
            first = value;
        }
        return new Selection(first, false);
    }

    void cycle(Option option, @Nullable String faction) {
        var selected = selection(option, faction);
        if (selected.value() == null) {
            set(option, faction, new JsonPrimitive(true));
        } else if (isOn(selected.value())) {
            set(option, faction, new JsonPrimitive(false));
        } else {
            set(option, faction, faction == null ? new JsonPrimitive(true) : null);
        }
    }

    JsonPrimitive parse(Option option, String input) {
        return option.parse(input, directory);
    }

    void set(Option option, @Nullable String faction, @Nullable JsonPrimitive value) {
        if (option.isGunModifier()) {
            for (var address : modifierAddresses(option.globalPath().get(2), faction)) {
                setModifierField(address, option.globalPath().getLast(), value);
            }
            return;
        }
        if (faction == null) {
            var address = new Address(option.section(), option.globalPath());
            if (startingValue(address) == null && sameValue(value, builtIn(option))
                && weaponDefaultPath(option) == null) edits.remove(address);
            else set(address, value);
            return;
        }
        for (String loadout : factions.get(faction)) set(loadoutAddress(option, loadout), value);
    }

    static boolean isOn(JsonElement value) {
        return value.isJsonPrimitive() && value.getAsBoolean();
    }

    private static @Nullable List<String> weaponDefaultPath(Option option) {
        var path = option.globalPath();
        if (path.size() == 5 && path.getFirst().equals("combat") && path.get(1).equals("weapons")) {
            return List.of("combat", path.get(3), path.get(4));
        }
        return null;
    }

    private static JsonPrimitive builtIn(Option option) {
        // A sparse user file uses the loader's fallback. A missing file starts with the shipped JSON.
        return switch (option.section()) {
            case REQUESTS -> option.key().equals("defaults.factionReward") ? new JsonPrimitive(0) : option.defaultValue();
            case INVENTORY -> {
                var path = option.globalPath();
                BigDecimal percent = path.contains("reputationPricePercent")
                    ? CommerceSettings.DEFAULT_PERCENT.get(path.getLast()) : null;
                yield percent == null ? option.defaultValue() : new JsonPrimitive(percent);
            }
            default -> option.defaultValue();
        };
    }

    private @Nullable JsonElement current(Address address) {
        var edit = edits.get(address);
        if (edit != null) return edit.isJsonNull() ? null : edit;
        return startingValue(address);
    }

    private @Nullable JsonElement startingValue(Address address) {
        var section = address.section();
        var base = resets.stream().anyMatch(scope -> includes(scope, address)) ? section.defaults : original.get(section);
        return field(base, address.path());
    }

    private @Nullable JsonElement optionValue(Option option, Address address) {
        if (!option.isGunModifier()) return current(address);
        var path = address.path();
        var entry = current(new Address(address.section(), path.subList(0, path.size() - 1)));
        return entry == null || !entry.isJsonObject() ? null : entry.getAsJsonObject().get(path.getLast());
    }

    private void setModifierField(Address address, String name, @Nullable JsonPrimitive value) {
        var entry = current(address);
        if (entry == null && value == null) return;
        var changed = entry == null || !entry.isJsonObject() ? new JsonObject() : entry.getAsJsonObject().deepCopy();
        if (value == null) changed.remove(name);
        else changed.add(name, value);
        set(address, changed);
    }

    private void set(Address address, @Nullable JsonElement value) {
        if (sameValue(value, startingValue(address))) edits.remove(address);
        else edits.put(address, value == null ? JsonNull.INSTANCE : value);
    }

    private static boolean sameValue(@Nullable JsonElement first, @Nullable JsonElement second) {
        if (first instanceof JsonPrimitive a && second instanceof JsonPrimitive b && a.isNumber() && b.isNumber()) {
            return a.getAsBigDecimal().compareTo(b.getAsBigDecimal()) == 0;
        }
        if (first instanceof JsonObject a && second instanceof JsonObject b) {
            return a.keySet().equals(b.keySet()) && a.keySet().stream().allMatch(key -> sameValue(a.get(key), b.get(key)));
        }
        if (first instanceof JsonArray a && second instanceof JsonArray b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!sameValue(a.get(i), b.get(i))) return false;
            }
            return true;
        }
        return Objects.equals(first, second);
    }

    void save() throws IOException {
        if (!hasEdits()) return;
        boolean editingLoadouts = resets.stream().anyMatch(scope -> scope.faction() != null)
            || edits.keySet().stream().anyMatch(key -> key.path().getFirst().equals("loadouts"));
        if (editingLoadouts && !factions.equals(readFactions(directory)))
            throw new IOException("NPC loadouts changed on disk");

        Map<Section, byte[]> previous = new EnumMap<>(Section.class);
        Map<Section, JsonObject> updated = new EnumMap<>(Section.class);
        for (var scope : resets) {
            Section section = scope.section();
            JsonObject latest = readForSave(section, previous, updated);
            if (!sameValue(scopeValues(scope, original.get(section)), scopeValues(scope, latest)))
                throw new IOException("Settings to reset changed on disk in " + section.fileName);
            restoreDefaults(scope, latest);
        }
        for (var entry : edits.entrySet()) {
            Address address = entry.getKey();
            Section section = address.section();
            JsonObject latest = readForSave(section, previous, updated);
            if (!sameValue(startingValue(address), field(latest, address.path())))
                throw new IOException("A setting changed on disk in " + section.fileName);
            writeField(latest, address.path(), entry.getValue());
        }

        updated.forEach(this::validate);

        Files.createDirectories(directory);
        var staged = new ArrayList<Write>();
        var committed = new ArrayList<Write>();
        try {
            for (var entry : updated.entrySet()) {
                var section = entry.getKey();
                Path path = directory.resolve(section.fileName);
                var write = new Write(path, Files.createTempFile(directory, "tnpc-config-", ".tmp"), previous.get(section));
                staged.add(write);
                Files.writeString(write.staged(), GSON.toJson(entry.getValue()) + "\n");
            }
            for (Write write : staged) {
                byte[] bytes = Files.exists(write.path()) ? Files.readAllBytes(write.path()) : null;
                if (!Arrays.equals(bytes, write.previous()))
                    throw new IOException("File changed while saving " + write.path().getFileName());
                install(write.staged(), write.path());
                committed.add(write);
            }
        } catch (IOException failure) {
            for (Write write : committed.reversed()) {
                try {
                    if (write.previous() == null) Files.deleteIfExists(write.path());
                    else {
                        try {
                            Files.write(write.staged(), write.previous());
                            install(write.staged(), write.path());
                        } finally {
                            Files.deleteIfExists(write.staged());
                        }
                    }
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
            throw failure;
        } finally {
            for (Write write : staged) Files.deleteIfExists(write.staged());
        }
        original.putAll(updated);
        edits.clear();
        resets.clear();
    }

    private JsonObject readForSave(Section section, Map<Section, byte[]> previous,
                                   Map<Section, JsonObject> updated) throws IOException {
        var latest = updated.get(section);
        if (latest == null) {
            Path path = directory.resolve(section.fileName);
            byte[] bytes = Files.exists(path) ? Files.readAllBytes(path) : null;
            previous.put(section, bytes);
            latest = bytes == null ? section.defaults.deepCopy()
                : JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            updated.put(section, latest);
        }
        return latest;
    }

    private void validate(Section section, JsonObject json) {
        switch (section) {
            case BEHAVIOR -> validateBehavior(json);
            case QUESTS -> {
                ordered(section, json, null, "progression.aimError.minimumMultiplier", "progression.aimError.levelZeroMultiplier", false);
                ordered(section, json, null, "progression.weaponSpread.minimumMultiplier", "progression.weaponSpread.levelZeroMultiplier", false);
            }
            case REPUTATION -> ordered(section, json, null, "hostileAt", "tradeMinimum", true);
            case DIALOGUE -> {
                if (edits.containsKey(new Address(section, List.of("genericProfile")))) {
                    var option = section.options.stream().filter(item -> item.key().equals("genericProfile")).findFirst().orElseThrow();
                    option.parse(json.get("genericProfile").getAsString(), directory);
                }
            }
            default -> {}
        }
    }

    private void validateBehavior(JsonObject json) {
        validateBehaviorRanges(json, null);
        var loadouts = json.getAsJsonObject("loadouts");
        boolean combatEdited = resets.stream().anyMatch(scope -> scope.section() == Section.BEHAVIOR)
            || edits.keySet().stream().anyMatch(address -> address.section() == Section.BEHAVIOR
            && (address.path().getFirst().equals("combat")
            || (address.path().size() > 2 && address.path().getFirst().equals("loadouts") && address.path().get(2).equals("combat"))));
        CombatSettings.Profile base = combatEdited ? parseCombat(json, CombatSettings.DEFAULTS, null) : null;
        if (loadouts == null) return;
        for (var entry : loadouts.entrySet()) {
            validateBehaviorRanges(json, entry.getKey());
            if (base != null) parseCombat(entry.getValue().getAsJsonObject(), base, entry.getKey());
        }
    }

    private static CombatSettings.Profile parseCombat(JsonObject root, CombatSettings.Profile base, @Nullable String loadout) {
        var combat = root.getAsJsonObject("combat");
        if (combat == null) return base;
        try {
            return CombatSettings.parse(combat, base);
        } catch (IllegalArgumentException error) {
            throw new ConfigOptionRules.InvalidValue("combat", loadout == null ? "combat" : loadout, error.getMessage());
        }
    }

    private static void validateBehaviorRanges(JsonObject json, @Nullable String loadout) {
        Section section = Section.BEHAVIOR;
        ordered(section, json, loadout, "rest.minDurationTicks", "rest.maxDurationTicks", false);
        ordered(section, json, loadout, "rest.minCooldownTicks", "rest.maxCooldownTicks", false);
        ordered(section, json, loadout, "rest.conversation.minIntervalTicks", "rest.conversation.maxIntervalTicks", false);
        ordered(section, json, loadout, "perception.restingRange", "perception.calmRange", false);
        ordered(section, json, loadout, "perception.calmRange", "perception.alertRange", false);
        ordered(section, json, loadout, "damageEscape.minDistance", "damageEscape.searchRadius", false);
    }

    private static void ordered(Section section, JsonObject json, @Nullable String loadout,
                                String min, String max, boolean strict) {
        var minPath = List.of(min.split("\\."));
        var maxPath = List.of(max.split("\\."));
        var lower = effectiveNumber(section, json, minPath, loadout);
        var upper = effectiveNumber(section, json, maxPath, loadout);
        if (lower == null || upper == null) return;
        int comparison = lower.compareTo(upper);
        if (comparison > 0 || (strict && comparison == 0)) {
            throw new ConfigOptionRules.InvalidValue(strict ? "order_strict" : "order",
                section.id, loadout == null ? "" : " / " + loadout, min, max);
        }
    }

    private static @Nullable BigDecimal effectiveNumber(Section section, JsonObject json, List<String> path, @Nullable String loadout) {
        var value = loadout == null ? null : field(json, appendAll(List.of("loadouts", loadout), path));
        if (value == null) value = field(json, path);
        if (value == null) value = field(section.defaults, path);
        return value == null ? null : value.getAsBigDecimal();
    }

    private static Map<String, List<String>> readFactions(Path directory) throws IOException {
        Path path = directory.resolve("tacznpc_loadouts.json");
        JsonObject defaults = JsonParser.parseString(DefaultConfigJson.LOADOUTS).getAsJsonObject();
        var factions = new TreeMap<String, List<String>>();
        var loadoutFactions = new TreeMap<String, String>();
        loadoutFactions.put("default", "default");
        JsonObject loadouts = Files.exists(path) && Files.size(path) == 0 ? defaults : read(path, defaults);
        for (var entry : loadouts.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                String loadout = entry.getKey();
                loadoutFactions.put(loadout, NpcRelations.read(loadout, entry.getValue().getAsJsonObject()).faction());
            }
        }
        loadoutFactions.forEach((loadout, faction) -> factions.computeIfAbsent(faction, ignored -> new ArrayList<>()).add(loadout));
        factions.replaceAll((faction, members) -> List.copyOf(members));
        return Map.copyOf(factions);
    }

    private static void collect(Section section, JsonObject object, List<String> prefix,
                                @Nullable String globalRoot, List<Option> output) {
        for (var entry : object.entrySet()) {
            String key = entry.getKey();
            if (prefix.isEmpty() && !isGlobalKey(key)) continue;
            List<String> path = appendAll(prefix, List.of(key));
            if (section.id.equals("behavior") && path.equals(WEAPON_MODIFIERS)) continue;
            var value = entry.getValue();
            if (value.isJsonObject()) {
                collect(section, value.getAsJsonObject(), path, globalRoot, output);
            } else if (value instanceof JsonPrimitive primitive) {
                List<String> loadoutPath = null;
                if (globalRoot != null && (globalRoot.isEmpty() || path.getFirst().equals(globalRoot))
                    && !path.getFirst().equals("campfires")
                    && (!section.id.equals("offline_actions") || path.getFirst().equals("offlineActions"))) {
                    loadoutPath = globalRoot.isEmpty() ? path : path.subList(1, path.size());
                }
                output.add(new Option(section, path, loadoutPath, primitive));
            }
        }
    }

    private static Address loadoutAddress(Option option, String loadout) {
        return new Address(option.section(), appendAll(List.of("loadouts", loadout), option.loadoutPath()));
    }

    private static List<String> appendAll(List<String> prefix, List<String> keys) {
        var parts = new ArrayList<>(prefix);
        parts.addAll(keys);
        return List.copyOf(parts);
    }

    @Nullable private static JsonElement field(JsonObject object, List<String> path) {
        JsonElement cursor = object;
        for (String key : path.subList(0, path.size() - 1)) {
            if (cursor == null) return null;
            cursor = cursor.getAsJsonObject().get(key);
        }
        if (cursor == null) return null;
        var parent = cursor.getAsJsonObject();
        return parent.get(fieldName(parent, path));
    }

    private static String fieldName(JsonObject parent, List<String> path) {
        String name = path.getLast();
        if (path.size() < 2 || !path.get(path.size() - 2).equals("reputationPricePercent") || parent.has(name)) return name;
        // Keep editing the stored alias when an older config uses Portuguese tier IDs.
        return parent.keySet().stream().filter(key -> ReputationConfig.canonicalTier(key).equals(name)).findFirst().orElse(name);
    }

    private static void writeField(JsonObject object, List<String> path, JsonElement value) {
        JsonObject cursor = object;
        for (String key : path.subList(0, path.size() - 1)) {
            if (!cursor.has(key)) {
                if (value.isJsonNull()) return;
                cursor.add(key, new JsonObject());
            }
            cursor = cursor.getAsJsonObject(key);
        }
        String name = fieldName(cursor, path);
        if (value.isJsonNull()) cursor.remove(name);
        else cursor.add(name, value);
    }

    private static JsonObject read(Path path, JsonObject defaults) throws IOException {
        if (Files.notExists(path)) return defaults.deepCopy();
        try {
            return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        } catch (RuntimeException exception) {
            throw new IOException("Cannot read " + path.getFileName(), exception);
        }
    }

    private static void install(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
