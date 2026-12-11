package mod.cdv.tnpc.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import mod.cdv.tnpc.data.DefaultConfigJson;
import mod.cdv.tnpc.data.NpcRelations;
import org.jetbrains.annotations.Nullable;

final class ToggleConfigFiles {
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
        final List<Toggle> toggles;

        Section(String id, String defaults, @Nullable String globalRoot) {
            this.id = id;
            this.fileName = "tacznpc_" + id + ".json";
            this.defaults = JsonParser.parseString(defaults).getAsJsonObject();
            var list = new ArrayList<Toggle>();
            collect(this, this.defaults, List.of(), globalRoot, list);
            this.toggles = List.copyOf(list);
        }
    }

    enum Choice {
        ON, OFF, INHERIT, MIXED;

        static Choice of(boolean value) { return value ? ON : OFF; }
    }

    record Toggle(Section section, List<String> globalPath, @Nullable List<String> loadoutPath, boolean defaultValue) {
        String labelKey() { return "tacznpcs.config.option." + section.id + "." + String.join(".", globalPath); }
    }

    private record Address(Section section, List<String> path) {}
    private record Write(Path path, Path staged, @Nullable byte[] previous) {}

    private final Path directory;
    private final Map<Section, JsonObject> original = new EnumMap<>(Section.class);
    private final Map<Address, Choice> edits = new HashMap<>();
    private final Map<String, List<String>> factions;

    ToggleConfigFiles(Path directory) throws IOException {
        this.directory = directory;
        factions = readFactions(directory);
        for (Section section : Section.values()) {
            var json = read(directory.resolve(section.fileName), section.defaults);
            for (Toggle toggle : section.toggles) {
                existing(json, toggle.globalPath());
                if (toggle.loadoutPath() != null) {
                    for (List<String> loadouts : factions.values()) {
                        for (String loadout : loadouts) existing(json, loadoutAddress(toggle, loadout).path());
                    }
                }
            }
            original.put(section, json);
        }
    }

    List<String> factions() { return factions.keySet().stream().sorted().toList(); }
    boolean hasEdits() { return !edits.isEmpty(); }

    Choice global(Toggle option) {
        Choice saved = choice(new Address(option.section(), option.globalPath()));
        return saved == Choice.INHERIT ? Choice.of(option.defaultValue()) : saved;
    }

    Choice faction(Toggle option, String faction) {
        Choice result = null;
        for (String loadout : factions.get(faction)) {
            Choice value = choice(loadoutAddress(option, loadout));
            if (result != null && value != result) return Choice.MIXED;
            result = value;
        }
        return result;
    }

    void cycle(Toggle option, @Nullable String faction) {
        if (faction == null) {
            var address = new Address(option.section(), option.globalPath());
            Choice next = global(option) == Choice.ON ? Choice.OFF : Choice.ON;
            if (next == Choice.of(option.defaultValue())
                && existing(original.get(option.section()), address.path()) == Choice.INHERIT) edits.remove(address);
            else set(address, next);
            return;
        }
        Choice next = switch (faction(option, faction)) {
            case ON -> Choice.OFF;
            case OFF -> Choice.INHERIT;
            case INHERIT, MIXED -> Choice.ON;
        };
        for (String loadout : factions.get(faction)) set(loadoutAddress(option, loadout), next);
    }

    private Choice choice(Address address) {
        return edits.getOrDefault(address, existing(original.get(address.section()), address.path()));
    }

    private void set(Address address, Choice value) {
        if (value == existing(original.get(address.section()), address.path())) edits.remove(address);
        else edits.put(address, value);
    }

    void save() throws IOException {
        if (edits.isEmpty()) return;
        boolean editingLoadouts = edits.keySet().stream().anyMatch(key -> key.path().getFirst().equals("loadouts"));
        if (editingLoadouts && !factions.equals(readFactions(directory)))
            throw new IOException("NPC loadouts changed on disk");

        Map<Section, byte[]> previous = new EnumMap<>(Section.class);
        Map<Section, JsonObject> updated = new EnumMap<>(Section.class);
        for (var entry : edits.entrySet()) {
            Address address = entry.getKey();
            Section section = address.section();
            if (!updated.containsKey(section)) {
                Path path = directory.resolve(section.fileName);
                byte[] bytes = Files.exists(path) ? Files.readAllBytes(path) : null;
                previous.put(section, bytes);
                updated.put(section, bytes == null ? section.defaults.deepCopy()
                    : JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject());
            }
            var latest = updated.get(section);
            if (!Objects.equals(field(original.get(section), address.path()), field(latest, address.path())))
                throw new IOException("A setting changed on disk in " + section.fileName);
            writeField(latest, address.path(), entry.getValue());
        }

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
                                @Nullable String globalRoot, List<Toggle> output) {
        for (var entry : object.entrySet()) {
            String key = entry.getKey();
            if (prefix.isEmpty() && (key.equals("loadouts") || key.equals("factions"))) continue;
            List<String> path = append(prefix, key);
            var value = entry.getValue();
            if (value.isJsonObject()) {
                collect(section, value.getAsJsonObject(), path, globalRoot, output);
            } else if (value instanceof JsonPrimitive primitive && primitive.isBoolean()) {
                List<String> loadoutPath = null;
                if (globalRoot != null && !path.getFirst().equals("campfires")) {
                    loadoutPath = globalRoot.isEmpty() ? path : path.subList(1, path.size());
                }
                output.add(new Toggle(section, path, loadoutPath, primitive.getAsBoolean()));
            }
        }
    }

    private static Address loadoutAddress(Toggle option, String loadout) {
        var path = new ArrayList<>(List.of("loadouts", loadout));
        path.addAll(option.loadoutPath());
        return new Address(option.section(), List.copyOf(path));
    }

    private static List<String> append(List<String> prefix, String key) {
        var parts = new ArrayList<>(prefix);
        parts.add(key);
        return List.copyOf(parts);
    }

    private static Choice existing(JsonObject object, List<String> path) {
        JsonElement value = field(object, path);
        return value == null ? Choice.INHERIT : Choice.of(value.getAsBoolean());
    }

    @Nullable private static JsonElement field(JsonObject object, List<String> path) {
        JsonElement cursor = object;
        for (String key : path) {
            if (cursor == null) return null;
            cursor = cursor.getAsJsonObject().get(key);
        }
        return cursor;
    }

    private static void writeField(JsonObject object, List<String> path, Choice choice) {
        JsonObject cursor = object;
        for (String key : path.subList(0, path.size() - 1)) {
            if (!cursor.has(key)) {
                if (choice == Choice.INHERIT) return;
                cursor.add(key, new JsonObject());
            }
            cursor = cursor.getAsJsonObject(key);
        }
        if (choice == Choice.INHERIT) cursor.remove(path.getLast());
        else cursor.addProperty(path.getLast(), choice == Choice.ON);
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
