package mod.cdv.tnpc.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.DamageEscapeEvents;
import mod.cdv.tnpc.merchant.MerchantConfig;
import mod.cdv.tnpc.merchant.MerchantDialogue;
import mod.cdv.tnpc.merchant.MerchantDialogue.Line;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = "tacznpcs")
public final class MerchantHomes {
    private static final String KEY = "tnpcMerchantHome";
    public static final String ORDER_PREFIX = "tnpc_merchant_";
    private static final int PANIC_TICKS = 100;
    private static final double GUIDE_DANGER_RADIUS = 24.0;

    private MerchantHomes() {}

    private static CompoundTag state(AutoGunOperator npc) {
        return npc.getPersistentData().getCompound(KEY);
    }

    private static CompoundTag edit(AutoGunOperator npc) {
        var tag = state(npc);
        npc.getPersistentData().put(KEY, tag);
        return tag;
    }

    @Nullable private static ServerPlayer guide(AutoGunOperator npc) {
        var tag = state(npc);
        return tag.hasUUID("guide") && npc.level() instanceof ServerLevel level
            ? level.getServer().getPlayerList().getPlayer(tag.getUUID("guide")) : null;
    }

    public static boolean isEscorting(AutoGunOperator npc) {
        return state(npc).hasUUID("guide") && MerchantConfig.isMerchant(npc);
    }

    public static boolean nonCombatEscort(AutoGunOperator npc) {
        if (!state(npc).hasUUID("guide")) return false;
        var profile = MerchantConfig.forNpc(npc);
        return profile != null && profile.fleeDuringEscort();
    }

    @Nullable public static BlockPos shop(AutoGunOperator npc, ServerLevel level) {
        var tag = state(npc);
        if (!tag.contains("shop") || !tag.getString("dimension").equals(level.dimension().location().toString())) return null;
        return BlockPos.of(tag.getLong("shop"));
    }

    public static boolean holdsPosition(AutoGunOperator npc) {
        if (!(npc.level() instanceof ServerLevel level) || !MerchantConfig.isMerchant(npc)) return false;
        return state(npc).hasUUID("guide") || shop(npc, level) != null;
    }

    public static String decorate(String json, AutoGunOperator npc, ServerPlayer player) {
        var root = JsonParser.parseString(json).getAsJsonObject();
        var nodes = root.getAsJsonObject("nodes");
        for (var entry : nodes.entrySet()) {
            if (!(entry.getValue() instanceof JsonObject node) || !node.has("choices")) continue;
            var updated = new JsonArray();
            for (var raw : node.getAsJsonArray("choices")) {
                var text = raw.getAsJsonObject().get("text");
                if (text == null) {
                    updated.add(raw);
                } else {
                    String label = text.getAsString();
                    if (!label.equals("Want to travel with me?") && !label.equals("Need help with something?")) updated.add(raw);
                }
            }
            node.add("choices", updated);
        }
        String start = root.get("start").getAsString();
        String id = "tnpc_merchant_shop";
        while (nodes.has(id)) id = "_" + id;
        var profile = MerchantConfig.forNpc(npc);
        var dialogue = profile.dialogue();
        var startChoices = nodes.getAsJsonObject(start).getAsJsonArray("choices");
        startChoices.add(Companions.link(dialogue.text(Line.ABOUT_SHOP), id));
        var options = new JsonArray();
        var reply = new JsonObject();
        var currentGuide = guide(npc);
        if (currentGuide == player) {
            showRequirements(nodes, id, reply, options, profile, Line.SHOWING_SHOP);
            options.add(Companions.action(dialogue.text(Line.SETTLE_OPTION), ORDER_PREFIX + "settle"));
            options.add(Companions.action(dialogue.text(Line.CANCEL_OPTION), ORDER_PREFIX + "cancel"));
        } else if (currentGuide != null) {
            reply.addProperty("text", dialogue.text(Line.ALREADY_GUIDED));
        } else if (npc.level() instanceof ServerLevel level && shop(npc, level) != null) {
            reply.addProperty("text", dialogue.text(Line.HAS_SHOP));
        } else {
            showRequirements(nodes, id, reply, options, profile, Line.LOOKING_FOR_SHOP);
            options.add(Companions.action(dialogue.text(Line.INVITE_OPTION), ORDER_PREFIX + "invite"));
        }
        options.add(Companions.link(dialogue.text(Line.BACK_OPTION), start));
        reply.add("choices", options);
        nodes.add(id, reply);
        String result = root.toString();
        if (result.length() > 30000) throw new IllegalArgumentException("Merchant dialogue exceeds ADM packet limit");
        return result;
    }

    static void showRequirements(JsonObject nodes, String shopId, JsonObject reply, JsonArray options,
                                 MerchantConfig.Profile profile, Line introduction) {
        var dialogue = profile.dialogue();
        String text = dialogue.text(introduction);
        var requirements = houseRequirements(profile.house(), dialogue);
        if (text.isBlank()) {
            reply.add("text", requirements);
            return;
        }
        var lines = new JsonArray();
        lines.add(text);
        lines.addAll(requirements);
        reply.add("text", lines);

        // ADM only shows the first six wrapped lines. Keep the requirements reachable on their own.
        String requirementsId = shopId + "_requirements";
        while (nodes.has(requirementsId)) requirementsId = "_" + requirementsId;
        var details = new JsonObject();
        details.add("text", requirements);
        var choices = new JsonArray();
        choices.add(Companions.link(dialogue.text(Line.BACK_OPTION), shopId));
        details.add("choices", choices);
        nodes.add(requirementsId, details);
        options.add(Companions.link(dialogue.text(Line.REQUIREMENTS_OPTION), requirementsId));
    }

    static JsonArray houseRequirements(MerchantConfig.House rules, MerchantDialogue dialogue) {
        var lines = new JsonArray();
        // ADM expands these tokens in the client's language after receiving the dialogue.
        lines.add(dialogue.text(Line.ROOM_REQUIREMENTS)
            .replace("{height}", Integer.toString(rules.minInteriorHeight()))
            .replace("{light}", Integer.toString(rules.minBlockLight()))
            .replace("{floorSpace}", Integer.toString(CompanionHomeConfig.settings().minimumFloorBlocks())));
        if (rules.requiresBed()) lines.add("1 × {{tacznpcs.merchant.house.bed}}");
        for (var requirement : rules.requiredBlocks()) {
            Component name = requirement.displayName();
            String display = name.getContents() instanceof TranslatableContents translated && translated.getArgs().length == 0
                ? "{{" + translated.getKey() + "}}" : name.getString();
            String group = requirement.tag() ? " ({{tacznpcs.merchant.house.any_matching_block}})" : "";
            lines.add(requirement.count() + " × " + display + group);
        }
        return lines;
    }

    public record OrderResult(boolean accepted, Component message) {}

    public static OrderResult order(AutoGunOperator npc, ServerPlayer player, String order) {
        var profile = MerchantConfig.forNpc(npc);
        var dialogue = profile == null ? MerchantDialogue.DEFAULTS : profile.dialogue();
        if (profile == null || !(npc.level() instanceof ServerLevel level) || NpcConversations.partner(npc) != player
            || npc.isOpposedTo(player) || Companions.active(npc))
            return new OrderResult(false, dialogue.message(Line.ORDER_UNAVAILABLE));
        var currentGuide = guide(npc);
        return switch (order) {
            case ORDER_PREFIX + "invite" -> {
                if (currentGuide != null || shop(npc, level) != null)
                    yield new OrderResult(false, dialogue.message(Line.PLACE_ALREADY_CHOSEN));
                var tag = edit(npc);
                tag.putUUID("guide", player.getUUID());
                tag.remove("dangerUntil");
                npc.setTarget(null);
                npc.setAggressive(false);
                npc.aim(false);
                npc.getNavigation().stop();
                npc.endResting();
                yield new OrderResult(true, dialogue.message(Line.INVITE_ACCEPTED));
            }
            case ORDER_PREFIX + "settle" -> {
                if (currentGuide != player) yield new OrderResult(false, dialogue.message(Line.WAITING_FOR_GUIDE));
                Component error = settle(npc, player, level, profile);
                yield error == null ? new OrderResult(true, dialogue.message(Line.SETTLE_ACCEPTED)) : new OrderResult(false, error);
            }
            case ORDER_PREFIX + "cancel" -> {
                if (currentGuide != player) yield new OrderResult(false, dialogue.message(Line.WAITING_FOR_GUIDE));
                stopEscort(npc);
                yield new OrderResult(true, dialogue.message(Line.CANCEL_ACCEPTED));
            }
            default -> new OrderResult(false, dialogue.message(Line.ORDER_UNAVAILABLE));
        };
    }

    @Nullable private static Component settle(AutoGunOperator npc, ServerPlayer player, ServerLevel level, MerchantConfig.Profile profile) {
        var dialogue = profile.dialogue();
        if (threat(npc) != null) return dialogue.message(Line.UNSAFE);
        var room = CompanionHomes.inspect(level, player.blockPosition());
        if (room == null) return dialogue.message(Line.INVALID_ROOM);
        if (!room.floor().contains(npc.blockPosition())) return dialogue.message(Line.NOT_INSIDE);
        Component issue = validate(level, room, profile.house(), dialogue);
        if (issue != null) return issue;
        var tag = edit(npc);
        tag.putString("dimension", level.dimension().location().toString());
        tag.putLong("shop", room.anchor().asLong());
        tag.putInt("minX", room.bounds().minX());
        tag.putInt("maxX", room.bounds().maxX());
        tag.putInt("minZ", room.bounds().minZ());
        tag.putInt("maxZ", room.bounds().maxZ());
        stopEscort(npc);
        return null;
    }

    @Nullable static Component validate(LevelReader level, HomeRoom.Room room, MerchantConfig.House rules, MerchantDialogue dialogue) {
        Set<BlockPos> fixtures = new HashSet<>();
        int clearColumns = 0;
        for (BlockPos feet : room.floor()) {
            if (level.getBrightness(LightLayer.BLOCK, feet) < rules.minBlockLight())
                return dialogue.format(Line.TOO_DARK, Map.of("light", Component.literal(Integer.toString(rules.minBlockLight()))));
            boolean clear = true;
            for (int dy = 0; dy < rules.minInteriorHeight(); dy++) {
                BlockPos pos = feet.above(dy);
                fixtures.add(pos);
                if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                    || !level.getFluidState(pos).isEmpty()) clear = false;
            }
            if (clear) clearColumns++;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos adjacent = feet.relative(side);
                // Furniture may occupy cells excluded by the walkable-floor scan.
                if (!room.floor().contains(adjacent) && room.bounds().contains(adjacent, 1)
                    && HomeRoom.hasRoof(level, adjacent)
                    && level.getBlockState(adjacent.above()).getCollisionShape(level, adjacent.above()).isEmpty()) {
                    fixtures.add(adjacent);
                }
            }
        }
        if (clearColumns < CompanionHomeConfig.settings().minimumFloorBlocks())
            return dialogue.format(Line.LOW_CEILING, Map.of("height", Component.literal(Integer.toString(rules.minInteriorHeight()))));
        var states = fixtures.stream().map(level::getBlockState).toList();
        if (rules.requiresBed() && states.stream().noneMatch(state ->
            state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD)) {
            return dialogue.format(Line.MISSING_BED, Component.translatable("tacznpcs.merchant.house.missing_bed"), Map.of());
        }
        for (var requirement : rules.requiredBlocks()) {
            long missing = requirement.count() - states.stream().filter(requirement::matches).count();
            if (missing > 0) {
                String key = requirement.tag() ? "tacznpcs.merchant.house.missing_group" : "tacznpcs.merchant.house.missing_block";
                var name = requirement.displayName();
                return dialogue.format(requirement.tag() ? Line.MISSING_GROUP : Line.MISSING_BLOCK,
                    Component.translatable(key, missing, name),
                    Map.of("count", Component.literal(Long.toString(missing)), "block", name));
            }
        }
        return null;
    }

    static boolean insideShop(AutoGunOperator npc, ServerLevel level, BlockPos shop) {
        var tag = state(npc);
        var bounds = new HomeRoom.Bounds(tag.getInt("minX"), tag.getInt("maxX"), tag.getInt("minZ"), tag.getInt("maxZ"));
        BlockPos pos = npc.blockPosition();
        return pos.getY() == shop.getY() && bounds.contains(pos) && HomeRoom.hasRoof(level, pos);
    }

    private static void stopEscort(AutoGunOperator npc) {
        var tag = state(npc);
        tag.remove("guide");
        tag.remove("dangerUntil");
        npc.getNavigation().stop();
        npc.setSprinting(false);
    }

    @Nullable static ServerPlayer escort(AutoGunOperator npc, ServerLevel level) {
        ServerPlayer player = guide(npc);
        return player != null && player.level() == level && player.isAlive() && !player.isSpectator()
            && !npc.isOpposedTo(player) ? player : null;
    }

    public static void tick(AutoGunOperator npc, ServerLevel level) {
        if (npc.tickCount % 20 != 0 || !state(npc).hasUUID("guide")) return;
        if (!MerchantConfig.isMerchant(npc) || escort(npc, level) == null) stopEscort(npc);
    }

    public static boolean panicking(AutoGunOperator npc) { return threat(npc) != null; }

    @Nullable static Vec3 threat(AutoGunOperator npc) {
        var tag = state(npc);
        if (!nonCombatEscort(npc) || tag.getLong("dangerUntil") <= npc.level().getGameTime()) return null;
        return new Vec3(tag.getDouble("dangerX"), tag.getDouble("dangerY"), tag.getDouble("dangerZ"));
    }

    @SubscribeEvent
    public static void attacked(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0 || !(event.getEntity().level() instanceof ServerLevel level)) return;
        var attacker = event.getSource().getEntity();
        if (!(attacker instanceof net.minecraft.world.entity.LivingEntity living) || attacker == event.getEntity()) return;
        Vec3 origin = DamageEscapeEvents.damageOrigin(event.getSource(), living);
        if (event.getEntity() instanceof AutoGunOperator npc && nonCombatEscort(npc)) {
            flee(npc, origin, level);
        } else if (event.getEntity() instanceof ServerPlayer player) {
            for (var merchant : level.getEntitiesOfClass(AutoGunOperator.class,
                player.getBoundingBox().inflate(GUIDE_DANGER_RADIUS),
                candidate -> nonCombatEscort(candidate) && guide(candidate) == player)) {
                flee(merchant, origin, level);
            }
        }
    }

    private static void flee(AutoGunOperator npc, Vec3 origin, ServerLevel level) {
        var tag = state(npc);
        boolean wasFleeing = tag.getLong("dangerUntil") > level.getGameTime();
        tag.putLong("dangerUntil", level.getGameTime() + PANIC_TICKS);
        tag.putDouble("dangerX", origin.x);
        tag.putDouble("dangerY", origin.y);
        tag.putDouble("dangerZ", origin.z);
        npc.setTarget(null);
        npc.endResting();
        if (!wasFleeing) npc.getNavigation().stop();
    }
}
