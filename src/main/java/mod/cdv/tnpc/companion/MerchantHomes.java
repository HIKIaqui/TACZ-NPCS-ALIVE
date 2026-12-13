package mod.cdv.tnpc.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.Set;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.entity.DamageEscapeEvents;
import mod.cdv.tnpc.merchant.MerchantConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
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
        var startChoices = nodes.getAsJsonObject(start).getAsJsonArray("choices");
        startChoices.add(Companions.link("About your shop…", id));
        var options = new JsonArray();
        var reply = new JsonObject();
        var currentGuide = guide(npc);
        if (currentGuide == player) {
            var rules = MerchantConfig.forNpc(npc).house();
            String bed = rules.requiresBed() ? ", a bed" : "";
            reply.addProperty("text", "Show me a lit room with enough open floor" + bed
                + " and at least " + rules.minInteriorHeight() + " blocks of headroom.");
            options.add(Companions.action("Set up your shop here.", ORDER_PREFIX + "settle"));
            options.add(Companions.action("Stop following me.", ORDER_PREFIX + "cancel"));
        } else if (currentGuide != null) {
            reply.addProperty("text", "Someone is already showing me a place for my shop.");
        } else if (npc.level() instanceof ServerLevel level && shop(npc, level) != null) {
            reply.addProperty("text", "I've set up shop here. I restock from the surrounding area each morning.");
        } else {
            reply.addProperty("text", "I sell whatever I can source nearby. I'm looking for a room to set up shop.");
            options.add(Companions.action("Follow me. I know a place for your shop.", ORDER_PREFIX + "invite"));
        }
        options.add(Companions.link("Back.", start));
        reply.add("choices", options);
        nodes.add(id, reply);
        String result = root.toString();
        if (result.length() > 30000) throw new IllegalArgumentException("Merchant dialogue exceeds ADM packet limit");
        return result;
    }

    @Nullable public static String order(AutoGunOperator npc, ServerPlayer player, String order) {
        var profile = MerchantConfig.forNpc(npc);
        if (profile == null || !(npc.level() instanceof ServerLevel level) || NpcConversations.partner(npc) != player
            || npc.isOpposedTo(player) || Companions.active(npc)) return "I can't take that order.";
        var currentGuide = guide(npc);
        return switch (order) {
            case ORDER_PREFIX + "invite" -> {
                if (currentGuide != null || shop(npc, level) != null) yield "I already have a place in mind.";
                var tag = edit(npc);
                tag.putUUID("guide", player.getUUID());
                tag.remove("dangerUntil");
                npc.setTarget(null);
                npc.setAggressive(false);
                npc.aim(false);
                npc.getNavigation().stop();
                npc.endResting();
                yield null;
            }
            case ORDER_PREFIX + "settle" -> currentGuide == player
                ? settle(npc, player, level, profile.house()) : "I'm waiting for my guide.";
            case ORDER_PREFIX + "cancel" -> {
                if (currentGuide != player) yield "I'm waiting for my guide.";
                stopEscort(npc);
                yield null;
            }
            default -> "I can't take that order.";
        };
    }

    @Nullable private static String settle(AutoGunOperator npc, ServerPlayer player, ServerLevel level, MerchantConfig.House rules) {
        if (threat(npc) != null) return "It's too dangerous right now. Ask me again when it's safe.";
        var room = CompanionHomes.inspect(level, player.blockPosition());
        if (room == null) return "I need a covered room with enough open floor space.";
        if (!room.floor().contains(npc.blockPosition())) return "Let me follow you inside the room first.";
        String issue = validate(level, room, rules);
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

    @Nullable static String validate(LevelReader level, HomeRoom.Room room, MerchantConfig.House rules) {
        Set<BlockPos> fixtures = new HashSet<>();
        int clearColumns = 0;
        for (BlockPos feet : room.floor()) {
            if (level.getBrightness(LightLayer.BLOCK, feet) < rules.minBlockLight())
                return "The shop needs more light. I need block light " + rules.minBlockLight() + " across the floor.";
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
            return "I need enough open floor with at least " + rules.minInteriorHeight() + " blocks of headroom.";
        var states = fixtures.stream().map(level::getBlockState).toList();
        if (rules.requiresBed() && states.stream().noneMatch(state ->
            state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD)) {
            return "I need a bed inside this room.";
        }
        for (var requirement : rules.requiredBlocks()) {
            if (states.stream().filter(requirement::matches).count() < requirement.count())
                return "I need " + requirement.count() + " × " + requirement.selector() + " inside this room.";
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
