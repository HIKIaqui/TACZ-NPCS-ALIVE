package mod.cdv.tnpc.merchant;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.reputation.ReputationConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

public final class MerchantConfig {
    public static final String DEFAULT_JSON = """
        {
          "armorer": {
            "xpPerCurrencyUnit": 0.1,
            "killReputationPenalty": 50,
            "fleeDuringEscort": true,
            "dialogue": %s,
            "prices": {
              "defaultPrice": 1,
              "byItem": {"minecraft:iron_sword": 10}
            },
            "house": {
              "minInteriorHeight": 3,
              "minBlockLight": 8,
              "requiresBed": true,
              "requiredBlocks": [
                {"block": "minecraft:smithing_table", "count": 1},
                {"block": "minecraft:barrel", "count": 2}
              ]
            },
            "restock": {
              "scavengingRollsByLevel": [2, 3, 4, 5],
              "defaultTargetStock": 4,
              "targetStockByItem": {"minecraft:iron_sword": 1}
            }
          }
        }
        """.formatted(MerchantDialogue.defaultJson().replace("\n", "\n    "));

    public record Requirement(String selector, ResourceLocation id, boolean tag, int count) {
        public boolean matches(BlockState state) {
            return tag ? state.is(BlockTags.create(id)) : state.is(BuiltInRegistries.BLOCK.get(id));
        }

        public Component displayName() {
            if (!tag) return BuiltInRegistries.BLOCK.get(id).getName();
            var name = StringUtils.capitalize(id.getPath().replaceAll("[_./-]+", " ").strip());
            return Component.literal(name);
        }
    }

    public record House(int minInteriorHeight, int minBlockLight, boolean requiresBed, List<Requirement> requiredBlocks) {}

    public record Restock(List<Integer> scavengingRollsByLevel, int defaultTargetStock, Map<Item, Integer> targetStockByItem) {
        public int rolls(long level) {
            return scavengingRollsByLevel.get((int) Math.min(Math.max(0, level), scavengingRollsByLevel.size() - 1));
        }
        public int target(Item item) { return targetStockByItem.getOrDefault(item, defaultTargetStock); }
    }

    public record Prices(int defaultPrice, Map<Item, Integer> byItem) {
        public int price(Item item, int inventoryPrice) {
            return byItem.getOrDefault(item, inventoryPrice > 0 ? inventoryPrice : defaultPrice);
        }
    }

    public record Profile(BigDecimal xpPerCurrencyUnit, int killReputationPenalty,
                          boolean fleeDuringEscort, House house, Restock restock, Prices prices, MerchantDialogue dialogue) {}

    private static volatile Map<String, Profile> profiles = Map.of();

    private MerchantConfig() {}

    public static Map<String, Profile> read(Path path) throws IOException {
        if (Files.notExists(path)) Files.writeString(path, DEFAULT_JSON);
        return parse(JsonParser.parseString(Files.readString(path)).getAsJsonObject());
    }

    public static void install(Map<String, Profile> fresh) { profiles = Map.copyOf(fresh); }

    @Nullable public static Profile forNpc(AutoGunOperator npc) {
        var template = npc.relationshipTemplate();
        return template == null || template.merchantProfile() == null ? null : profiles.get(template.merchantProfile());
    }

    public static boolean isMerchant(AutoGunOperator npc) { return forNpc(npc) != null; }

    public static Map<String, Profile> parse(JsonObject root) {
        var result = new TreeMap<String, Profile>();
        for (var entry : root.entrySet()) {
            try {
                String id = entry.getKey();
                if (!id.matches("[a-z0-9_.-]+")) throw new IllegalArgumentException("Invalid profile ID");
                var data = entry.getValue().getAsJsonObject();
                keys(data, Set.of("xpPerCurrencyUnit", "killReputationPenalty", "fleeDuringEscort", "house", "restock", "prices", "dialogue"));
                var rate = data.has("xpPerCurrencyUnit") ? number(data.get("xpPerCurrencyUnit")) : new BigDecimal("0.1");
                if (rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(1_000_000)) > 0
                    || rate.stripTrailingZeros().scale() > 12) throw new IllegalArgumentException("Invalid xpPerCurrencyUnit");
                result.put(id, new Profile(rate, integer(data, "killReputationPenalty", 50, 0, ReputationConfig.LIMIT),
                    bool(data, "fleeDuringEscort", true), house(object(data, "house")), restock(object(data, "restock")),
                    prices(object(data, "prices")), MerchantDialogue.parse(object(data, "dialogue"))));
            } catch (RuntimeException error) {
                throw new IllegalArgumentException("Merchant profile " + entry.getKey() + ": " + error.getMessage(), error);
            }
        }
        return Map.copyOf(result);
    }

    private static House house(JsonObject data) {
        keys(data, Set.of("minInteriorHeight", "minBlockLight", "requiresBed", "requiredBlocks"));
        var requirements = new ArrayList<Requirement>();
        if (data.has("requiredBlocks")) {
            var list = data.getAsJsonArray("requiredBlocks");
            if (list.size() > 4) throw new IllegalArgumentException("At most four extra house requirements");
            for (var value : list) {
                var rule = value.getAsJsonObject();
                keys(rule, Set.of("block", "count"));
                String selector = rule.get("block").getAsString();
                boolean tag = selector.startsWith("#");
                var id = ResourceLocation.parse(tag ? selector.substring(1) : selector);
                if (!tag && (!BuiltInRegistries.BLOCK.containsKey(id) || BuiltInRegistries.BLOCK.get(id).defaultBlockState().isAir()))
                    throw new IllegalArgumentException("Unknown house block " + selector);
                requirements.add(new Requirement(selector, id, tag, integer(rule, "count", 1, 1, Integer.MAX_VALUE)));
            }
        }
        return new House(integer(data, "minInteriorHeight", 3, 3, 32), integer(data, "minBlockLight", 8, 1, 15),
            bool(data, "requiresBed", true), List.copyOf(requirements));
    }

    private static Restock restock(JsonObject data) {
        keys(data, Set.of("scavengingRollsByLevel", "defaultTargetStock", "targetStockByItem"));
        var rolls = new ArrayList<Integer>();
        if (data.has("scavengingRollsByLevel")) {
            for (var roll : data.getAsJsonArray("scavengingRollsByLevel"))
                rolls.add(integer(roll, 0, 64));
            if (rolls.isEmpty()) throw new IllegalArgumentException("scavengingRollsByLevel must include level 0");
        } else rolls.addAll(List.of(2, 3, 4, 5));
        return new Restock(List.copyOf(rolls), integer(data, "defaultTargetStock", 4, 0, Integer.MAX_VALUE),
            itemValues(object(data, "targetStockByItem"), 0));
    }

    private static Prices prices(JsonObject data) {
        keys(data, Set.of("defaultPrice", "byItem"));
        return new Prices(integer(data, "defaultPrice", 1, 1, Integer.MAX_VALUE), itemValues(object(data, "byItem"), 1));
    }

    private static Map<Item, Integer> itemValues(JsonObject data, int minimum) {
        var values = new java.util.HashMap<Item, Integer>();
        for (var item : data.entrySet()) {
            var id = ResourceLocation.parse(item.getKey());
            if (!BuiltInRegistries.ITEM.containsKey(id) || BuiltInRegistries.ITEM.get(id) == net.minecraft.world.item.Items.AIR)
                throw new IllegalArgumentException("Unknown item " + id);
            values.put(BuiltInRegistries.ITEM.get(id), integer(item.getValue(), minimum, Integer.MAX_VALUE));
        }
        return Map.copyOf(values);
    }

    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) ? object.getAsJsonObject(key) : new JsonObject();
    }

    private static boolean bool(JsonObject object, String key, boolean fallback) {
        if (!object.has(key)) return fallback;
        var value = object.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Expected boolean " + key);
        return value.getAsBoolean();
    }

    private static BigDecimal number(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected a number");
        return value.getAsBigDecimal();
    }

    private static int integer(JsonElement value, int min, int max) {
        int result = number(value).intValueExact();
        if (result < min || result > max) throw new IllegalArgumentException("Expected " + min + ".." + max);
        return result;
    }

    private static int integer(JsonObject data, String key, int fallback, int min, int max) {
        return data.has(key) ? integer(data.get(key), min, max) : fallback;
    }

    private static void keys(JsonObject data, Set<String> allowed) {
        for (String name : data.keySet()) {
            if (!allowed.contains(name)) throw new IllegalArgumentException("Unknown setting " + name);
        }
    }
}
