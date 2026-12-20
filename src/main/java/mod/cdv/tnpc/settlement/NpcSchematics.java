package mod.cdv.tnpc.settlement;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

@EventBusSubscriber(modid = "tacznpcs")
public final class NpcSchematics {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final String STORAGE = "storage";
    static final String TREES = "tree_farm";
    static final String FARM = "farm";
    static final List<String> SUPPORT_TYPES = List.of(STORAGE, TREES, FARM);
    private static final List<String> EXAMPLES = List.of("sala_de_baus.json", "plantacao_de_arvores.json", "horta.json");
    private static final Set<String> FIELDS = Set.of("id", "template", "type", "factions", "loadouts", "capacity",
        "defaultMaterial", "materialOverrides", "positionOverrides", "upgradesTo", "minResidents", "dailyProduction");

    record Definition(ResourceLocation id, ResourceLocation template, String type, Set<String> factions,
                      Set<String> loadouts, int capacity, Item material, Map<ResourceLocation, Item> materialOverrides,
                      Map<BlockPos, Item> positionOverrides, List<ResourceLocation> upgrades,
                      int minResidents, Map<ResourceLocation, Integer> dailyProduction) {
        boolean matches(AutoGunOperator npc) {
            return (factions.isEmpty() || factions.contains(npc.getFactionId()))
                && (loadouts.isEmpty() || loadouts.contains(npc.getTemplateId()));
        }

        int specificity() {
            return (loadouts.isEmpty() ? 0 : 2) + (factions.isEmpty() ? 0 : 1);
        }
    }

    record Model(Definition definition, BuildingPlan plan) {}

    private static Map<ResourceLocation, Definition> definitions = Map.of();
    private static Map<ResourceLocation, Model> models = Map.of();
    private static Set<ResourceLocation> upgradeIds = Set.of();
    private static ResourceManager resources;

    private NpcSchematics() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        reload(event.getServer());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        definitions = Map.of();
        models = Map.of();
        upgradeIds = Set.of();
        resources = null;
        BuildingSupplies.clearCache();
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        // The vanilla template manager switches to the new data packs at the end of /reload.
        if (resources != server.getResourceManager()) {
            resources = server.getResourceManager();
            try {
                install(server, definitions);
            } catch (RuntimeException failure) {
                LOGGER.error("Could not refresh NPC building templates. Keeping previous models.", failure);
            }
        }
    }

    public static boolean reload(MinecraftServer server) {
        resources = server.getResourceManager();
        Path directory = server.getServerDirectory().resolve("config/NpcSchematicsConfig");
        try {
            boolean fresh = Files.notExists(directory);
            Files.createDirectories(directory);
            if (fresh) for (String file : List.of("abrigo_2.json", "abrigo_4.json")) copyExample(directory, file);
            var found = new TreeMap<ResourceLocation, Definition>();
            try (var files = Files.list(directory)) {
                for (Path file : files.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".json")).sorted().toList()) {
                    try {
                        Definition definition = parse(JsonParser.parseString(Files.readString(file)).getAsJsonObject());
                        if (found.putIfAbsent(definition.id(), definition) != null)
                            throw new IllegalArgumentException("Duplicate schematic ID " + definition.id());
                    } catch (RuntimeException failure) {
                        throw new IllegalArgumentException(file.getFileName() + ": " + failure.getMessage(), failure);
                    }
                }
            }
            // Also migrate 2.8.0 folders. Never overwrite custom files or re-add deleted examples on reload.
            Path marker = directory.resolve(".outbuildings-v1");
            if (Files.notExists(marker)) {
                for (String file : EXAMPLES) {
                    if (Files.exists(directory.resolve(file))) continue;
                    try (var input = NpcSchematics.class.getResourceAsStream("/npc_schematics/" + file)) {
                        if (input == null) throw new IOException("Missing bundled example " + file);
                        var example = parse(JsonParser.parseString(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject());
                        if (found.containsKey(example.id()) || found.values().stream().anyMatch(def -> def.type().equals(example.type()))) continue;
                        copyExample(directory, file);
                        found.put(example.id(), example);
                    }
                }
                Files.createFile(marker);
            }
            install(server, found);
            LOGGER.info("Loaded {} NPC building profiles from {}", found.size(), directory);
            return true;
        } catch (IOException | RuntimeException failure) {
            LOGGER.error("Could not load NPC building profiles. Keeping previous settings.", failure);
            return false;
        }
    }

    private static void copyExample(Path directory, String file) throws IOException {
        try (var input = NpcSchematics.class.getResourceAsStream("/npc_schematics/" + file)) {
            if (input == null) throw new IOException("Missing bundled example " + file);
            Files.copy(input, directory.resolve(file));
        }
    }

    private static void install(MinecraftServer server, Map<ResourceLocation, Definition> found) {
        var compiled = new TreeMap<ResourceLocation, Model>();
        for (Definition def : found.values()) {
            var template = server.getStructureManager().get(def.template())
                .orElseThrow(() -> new IllegalArgumentException(def.id() + " references missing template " + def.template()));
            try {
                var plan = BuildingPlan.fromTemplate(template, def);
                if (def.type().equals(STORAGE) && plan.chests().isEmpty())
                    throw new IllegalArgumentException("A storage template needs at least one normal chest");
                compiled.put(def.id(), new Model(def, plan));
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException(def.id() + ": " + failure.getMessage(), failure);
            }
        }
        for (Model model : compiled.values()) {
            for (ResourceLocation id : model.definition().upgrades()) {
                Model next = compiled.get(id);
                if (next == null) throw new IllegalArgumentException(model.definition().id() + " references missing upgrade " + id);
                if (!model.definition().type().equals(next.definition().type()))
                    throw new IllegalArgumentException(id + " must have the same type as " + model.definition().id());
                if (SUPPORT_TYPES.contains(model.definition().type())) {
                    if (next.definition().minResidents() <= model.definition().minResidents())
                        throw new IllegalArgumentException(id + " must have a larger minResidents");
                    if (!next.plan().chests().containsAll(model.plan().chests()))
                        throw new IllegalArgumentException(id + " must keep existing chests in place");
                } else if (next.plan().capacity() <= model.plan().capacity())
                    throw new IllegalArgumentException(id + " must increase housing capacity");
                if (!next.plan().beds().containsAll(model.plan().beds()))
                    throw new IllegalArgumentException(id + " must keep the previous beds in place");
            }
        }
        definitions = Map.copyOf(found);
        models = Map.copyOf(compiled);
        upgradeIds = found.values().stream().flatMap(def -> def.upgrades().stream()).collect(Collectors.toUnmodifiableSet());
    }

    static List<Model> baseShelters(AutoGunOperator npc) {
        return models.values().stream().filter(model -> model.definition().type().equals("shelter")
            && !upgradeIds.contains(model.definition().id()) && model.definition().matches(npc)).toList();
    }

    static List<Model> supportModels(String type, AutoGunOperator npc, int population) {
        return models.values().stream().filter(model -> model.definition().type().equals(type)
            && !upgradeIds.contains(model.definition().id()) && model.definition().matches(npc)
            && model.definition().minResidents() <= population).toList();
    }

    static Map<ResourceLocation, Integer> production(BuildingPlan plan, String type) {
        var def = definitions.get(plan.id());
        return def == null || !def.type().equals(type) ? Map.of() : def.dailyProduction();
    }

    static List<Model> supportUpgrades(String type, BuildingPlan previous, AutoGunOperator npc, int population) {
        var def = definitions.get(previous.id());
        if (def == null || !def.type().equals(type)) return List.of();
        return def.upgrades().stream().map(models::get).filter(next -> next.definition().matches(npc)
            && next.definition().minResidents() <= population && next.plan().chests().containsAll(previous.chests())).toList();
    }

    static List<Model> upgrades(BuildingPlan previous, AutoGunOperator npc) {
        // The built layout remains a saved snapshot; config reloads may still change future upgrade choices.
        Definition def = definitions.get(previous.id());
        if (def == null || !def.type().equals("shelter")) return List.of();
        return def.upgrades().stream().map(models::get).filter(model -> model != null && model.definition().matches(npc)
            && model.plan().capacity() > previous.capacity() && model.plan().beds().containsAll(previous.beds())).toList();
    }

    static boolean hasDeclaredUpgrade(BuildingPlan previous) {
        Definition definition = definitions.get(previous.id());
        return definition != null && !definition.upgrades().isEmpty();
    }

    static boolean enabled() { return !models.isEmpty(); }

    static Definition parse(JsonObject object) {
        for (String key : object.keySet()) {
            if (!FIELDS.contains(key)) throw new IllegalArgumentException("Unknown setting " + key);
        }
        ResourceLocation id = ResourceLocation.parse(text(object, "id"));
        ResourceLocation template = ResourceLocation.parse(text(object, "template"));
        String type = text(object, "type");
        if (!type.matches("[a-z][a-z0-9_-]*")) throw new IllegalArgumentException("Invalid structure type " + type);
        boolean support = SUPPORT_TYPES.contains(type);
        int beds = support && !object.has("capacity") ? 0 : integer(object, "capacity", 0, Integer.MAX_VALUE);
        if (type.equals("shelter") && beds == 0 || support && beds != 0) throw new IllegalArgumentException("Invalid capacity");
        if (!support && object.has("minResidents")) throw new IllegalArgumentException("minResidents requires a support structure");
        int minimum = object.has("minResidents") ? integer(object, "minResidents", 1, Integer.MAX_VALUE) : 1;
        var production = new LinkedHashMap<ResourceLocation, Integer>();
        if (object.has("dailyProduction")) {
            if (!type.equals(FARM) && !type.equals(TREES)) throw new IllegalArgumentException("Only farms can produce resources");
            var outputs = object.getAsJsonObject("dailyProduction");
            if (outputs.size() > 32) throw new IllegalArgumentException("Too many daily products (maximum 32)");
            for (String key : outputs.keySet()) {
                var product = BuiltInRegistries.ITEM.getKey(item(key));
                if (production.putIfAbsent(product, integer(outputs, key, 0, 4096)) != null)
                    throw new IllegalArgumentException("Duplicate daily product " + product);
            }
            production.values().removeIf(count -> count == 0);
        }
        var blocks = new HashMap<ResourceLocation, Item>();
        if (object.has("materialOverrides")) {
            var overrides = object.getAsJsonObject("materialOverrides");
            for (var entry : overrides.entrySet()) {
                ResourceLocation block = ResourceLocation.parse(entry.getKey());
                if (!BuiltInRegistries.BLOCK.containsKey(block)) throw new IllegalArgumentException("Unknown block " + block);
                blocks.put(block, item(text(overrides, entry.getKey())));
            }
        }
        var positions = new HashMap<BlockPos, Item>();
        if (object.has("positionOverrides")) {
            var overrides = object.getAsJsonObject("positionOverrides");
            for (String key : overrides.keySet()) {
                String[] coords = key.split(",", -1);
                if (coords.length != 3) throw new IllegalArgumentException("Expected x,y,z in positionOverrides");
                var pos = new BlockPos(Integer.parseInt(coords[0].strip()), Integer.parseInt(coords[1].strip()), Integer.parseInt(coords[2].strip()));
                if (positions.putIfAbsent(pos, item(text(overrides, key))) != null)
                    throw new IllegalArgumentException("Duplicate position override " + pos.toShortString());
            }
        }
        return new Definition(id, template, type, Set.copyOf(strings(object, "factions")), Set.copyOf(strings(object, "loadouts")),
            beds, item(text(object, "defaultMaterial")), Map.copyOf(blocks), Map.copyOf(positions),
            strings(object, "upgradesTo").stream().map(ResourceLocation::parse).distinct().toList(), minimum,
            java.util.Collections.unmodifiableMap(production));
    }

    private static int integer(JsonObject object, String key, int min, int max) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(key + " must be an integer");
        int amount = value.getAsBigDecimal().intValueExact();
        if (amount < min || amount > max) throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        return amount;
    }

    private static List<String> strings(JsonObject object, String key) {
        if (!object.has(key)) return List.of();
        var values = new java.util.ArrayList<String>();
        for (var value : object.getAsJsonArray(key)) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank())
                throw new IllegalArgumentException("Expected text in " + key);
            values.add(value.getAsString());
        }
        return List.copyOf(values);
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank())
            throw new IllegalArgumentException("Expected text in " + key);
        return value.getAsString();
    }

    private static Item item(String text) {
        ResourceLocation id = ResourceLocation.parse(text);
        Item item = BuiltInRegistries.ITEM.get(id);
        if (item == Items.AIR) throw new IllegalArgumentException("Unknown item " + id);
        return item;
    }
}
