package mod.cdv.tnpc.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public final class CompanionHomes {
    static final String ORDER_PREFIX = "tnpc_home_";
    private static final String HOME = "home";
    private static final int RETURNING = 1;
    private static final int AT_HOME = 2;
    private static final int SCAVENGING = 3;

    private CompanionHomes() {}

    static CompoundTag data(AutoGunOperator npc) {
        return Companions.data(npc).getCompound(HOME);
    }

    private static int mode(AutoGunOperator npc) {
        if (npc.getPersistentData().get(Companions.KEY) instanceof CompoundTag companion
            && companion.get(HOME) instanceof CompoundTag home) return home.getInt("mode");
        return 0;
    }

    public static boolean onHomeOrder(AutoGunOperator npc) {
        return mode(npc) != 0;
    }

    public static boolean atHome(AutoGunOperator npc) {
        return mode(npc) == AT_HOME;
    }

    @Nullable public static GlobalPos home(AutoGunOperator npc) {
        var tag = data(npc);
        var dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        return dimension != null && tag.contains("pos", Tag.TAG_LONG)
            ? GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimension), BlockPos.of(tag.getLong("pos"))) : null;
    }

    @Nullable public static GlobalPos returnDestination(AutoGunOperator npc) {
        return mode(npc) == RETURNING ? home(npc) : null;
    }

    public static boolean reached(AutoGunOperator npc, GlobalPos home) {
        return npc.blockPosition().getY() == home.pos().getY()
            && npc.distanceToSqr(Vec3.atBottomCenterOf(home.pos())) <= 2.25;
    }

    public static void finishArrival(AutoGunOperator npc) {
        if (onHomeOrder(npc)) data(npc).putInt("mode", AT_HOME);
        CompanionExpeditions.clearDeparture(npc);
    }

    public static void cancelOrder(AutoGunOperator npc) {
        if (onHomeOrder(npc)) data(npc).remove("mode");
        CompanionExpeditions.clearDeparture(npc);
    }

    @Nullable static HomeRoom.Room inspect(ServerLevel level, BlockPos start) {
        var settings = CompanionHomeConfig.settings();
        return HomeRoom.inspect(level, start, settings.minimumFloorBlocks(), settings.maximumFloorBlocks());
    }

    @Nullable public static BlockPos findUnoccupiedBed(ServerLevel level, BlockPos anchor) {
        var room = inspect(level, anchor);
        if (room == null) return null;
        BlockPos closest = null;
        for (BlockPos pos : room.floor()) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos bed = pos.relative(side);
                if (!HomeRoom.hasRoof(level, bed)) continue;
                var state = level.getBlockState(bed);
                if (!(state.getBlock() instanceof BedBlock) || state.getValue(BedBlock.PART) != BedPart.HEAD
                    || state.getValue(BedBlock.OCCUPIED)) continue;
                if (closest == null || bed.distSqr(anchor) < closest.distSqr(anchor)) closest = bed;
            }
        }
        return closest;
    }

    static boolean setHome(AutoGunOperator npc, ServerLevel level) {
        var room = inspect(level, npc.blockPosition());
        if (room == null) return false;

        var home = new CompoundTag();
        home.putString("dimension", level.dimension().location().toString());
        home.putLong("pos", room.anchor().asLong());
        var bounds = room.bounds();
        home.putInt("minX", bounds.minX());
        home.putInt("maxX", bounds.maxX());
        home.putInt("minZ", bounds.minZ());
        home.putInt("maxZ", bounds.maxZ());
        npc.getNpcInventory().releaseFarmHarvest();
        Companions.data(npc).put(HOME, home);
        npc.getNavigation().stop();
        return true;
    }

    static void startReturn(AutoGunOperator npc) {
        CompanionExpeditions.clearDeparture(npc);
        startOrder(npc, RETURNING);
    }

    static void startScavenging(AutoGunOperator npc) {
        startOrder(npc, SCAVENGING);
    }

    private static void startOrder(AutoGunOperator npc, int mode) {
        var companion = Companions.data(npc);
        companion.putBoolean("waiting", false);
        companion.putBoolean("catchingUp", false);
        data(npc).putInt("mode", mode);
        npc.getNavigation().stop();
        npc.setSprinting(false);
        npc.endResting();
    }

    static HomeRoom.Bounds bounds(AutoGunOperator npc) {
        var home = data(npc);
        return new HomeRoom.Bounds(home.getInt("minX"), home.getInt("maxX"), home.getInt("minZ"), home.getInt("maxZ"));
    }

    static boolean lighting(AutoGunOperator npc) { return data(npc).getBoolean("lighting"); }
    static void setLighting(AutoGunOperator npc, boolean value) { data(npc).putBoolean("lighting", value); }

    static void decorate(AutoGunOperator npc, JsonObject nodes, JsonArray orders, String ordersId) {
        if (home(npc) == null) {
            orders.add(Companions.action("Set home here.", ORDER_PREFIX + "set"));
            return;
        }

        orders.add(Companions.action("Return home.", ORDER_PREFIX + "return"));
        String manageId = "tnpc_manage_home";
        while (nodes.has(manageId) || ordersId.equals(manageId)) manageId = "_" + manageId;
        var menu = new JsonObject();
        menu.addProperty("text", "What should I do around the house?");
        var choices = new JsonArray();
        choices.add(Companions.action(lighting(npc) ? "Stop lighting the house." : "Light the house.",
            ORDER_PREFIX + (lighting(npc) ? "lighting_off" : "lighting_on")));
        String farmingId = "tnpc_manage_farming";
        while (nodes.has(farmingId) || ordersId.equals(farmingId) || manageId.equals(farmingId)) farmingId = "_" + farmingId;
        var farming = new JsonObject();
        farming.addProperty("text", "What should I do with the crops?");
        var farmChoices = new JsonArray();
        boolean farmingEnabled = HomeFarms.enabled(npc);
        farmChoices.add(Companions.action(farmingEnabled ? "Stop farming." : "Start farming.",
            ORDER_PREFIX + (farmingEnabled ? "farm_stop" : "farm_start")));
        farmChoices.add(Companions.action("Take care of this farm.", ORDER_PREFIX + "farm_here"));
        farmChoices.add(Companions.action("Set a farming chest.", ORDER_PREFIX + "farm_chest"));
        if (HomeChestOrders.target(npc, HomeChestOrders.Purpose.FARM) != null) {
            farmChoices.add(Companions.action("Use automatic chest selection.", ORDER_PREFIX + "farm_auto_chests"));
        }
        farmChoices.add(Companions.link("Back.", manageId));
        farming.add("choices", farmChoices);
        nodes.add(farmingId, farming);
        choices.add(Companions.link("About Farming", farmingId));
        String scavengingId = "tnpc_manage_scavenging";
        while (nodes.has(scavengingId) || ordersId.equals(scavengingId) || manageId.equals(scavengingId))
            scavengingId = "_" + scavengingId;
        var scavenging = new JsonObject();
        scavenging.addProperty("text", "What should I do about supplies?");
        var scavengingChoices = new JsonArray();
        scavengingChoices.add(Companions.action("Go look for supplies.", ORDER_PREFIX + "scavenge"));
        scavengingChoices.add(Companions.action("Set a loot chest.", ORDER_PREFIX + "loot_chest"));
        scavengingChoices.add(Companions.link("Back.", manageId));
        scavenging.add("choices", scavengingChoices);
        nodes.add(scavengingId, scavenging);
        choices.add(Companions.link("About Scavenging", scavengingId));
        choices.add(Companions.action("Set a new home here.", ORDER_PREFIX + "set"));
        choices.add(Companions.link("Back.", ordersId));
        menu.add("choices", choices);
        nodes.add(manageId, menu);
        orders.add(Companions.link("Manage Home…", manageId));
    }

    @Nullable public static String order(AutoGunOperator npc, ServerPlayer player, String id) {
        if (!Companions.owns(npc, player) || NpcConversations.partner(npc) != player
            || !(npc.level() instanceof ServerLevel level)) return "This order is only for your follower.";
        if (id.equals(ORDER_PREFIX + "set")) {
            return setHome(npc, level) ? null : "I need a sheltered room with enough clear floor space.";
        }
        var home = home(npc);
        if (home == null) return "Set a home for me first.";

        return switch (id) {
            case ORDER_PREFIX + "return" -> {
                if (level.getServer().getLevel(home.dimension()) == null) yield "I can't travel to that home from here.";
                startReturn(npc);
                yield null;
            }
            case ORDER_PREFIX + "scavenge" -> CompanionExpeditions.start(npc, player, level);
            case ORDER_PREFIX + "loot_chest" -> {
                HomeChestOrders.begin(npc, player, HomeChestOrders.Purpose.LOOT);
                yield null;
            }
            case ORDER_PREFIX + "farm_chest" -> {
                HomeChestOrders.begin(npc, player, HomeChestOrders.Purpose.FARM);
                yield null;
            }
            case ORDER_PREFIX + "farm_auto_chests" -> {
                HomeChestOrders.clear(npc, player, HomeChestOrders.Purpose.FARM);
                yield null;
            }
            case ORDER_PREFIX + "farm_start" -> HomeFarms.start(npc, level, false);
            case ORDER_PREFIX + "farm_here" -> HomeFarms.start(npc, level, true);
            case ORDER_PREFIX + "farm_stop" -> {
                HomeFarms.stop(npc);
                yield null;
            }
            case ORDER_PREFIX + "lighting_on" -> {
                setLighting(npc, true);
                yield null;
            }
            case ORDER_PREFIX + "lighting_off" -> {
                setLighting(npc, false);
                yield null;
            }
            default -> "I don't recognize that order.";
        };
    }

    @Nullable public static GlobalPos walkingDestination(AutoGunOperator npc, ServerLevel level) {
        if (!onHomeOrder(npc)) return null;
        var home = home(npc);
        if (home == null || home.dimension() != level.dimension()) return null;
        if (mode(npc) == SCAVENGING) return CompanionExpeditions.waypoint(npc);
        if (atHome(npc) && (npc.doingHomeWork() || reached(npc, home) || insideHome(level, home, bounds(npc), npc.blockPosition()))) return null;
        return home;
    }

    static boolean insideHome(ServerLevel level, GlobalPos home, HomeRoom.Bounds bounds, BlockPos pos) {
        return pos.getY() == home.pos().getY() && bounds.contains(pos) && HomeRoom.hasRoof(level, pos);
    }
}
