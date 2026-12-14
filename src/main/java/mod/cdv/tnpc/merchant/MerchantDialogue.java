package mod.cdv.tnpc.merchant;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;

public final class MerchantDialogue {
    public enum Line {
        ABOUT_SHOP("aboutShop", "About your shop…"),
        ACTIVITY("activity", "I sell supplies from around here."),
        LOOKING_FOR_SHOP("lookingForShop", ""),
        SHOWING_SHOP("showingShop", ""),
        ALREADY_GUIDED("alreadyGuided", "Someone is already showing me a place for my shop."),
        HAS_SHOP("hasShop", "I've set up shop here. I restock from the surrounding area each morning."),
        REQUIREMENTS_OPTION("requirementsOption", "What does the shop need?"),
        ROOM_REQUIREMENTS("roomRequirements", "{{tacznpcs.merchant.house.room}} {height} {{tacznpcs.merchant.house.headroom}}"),
        INVITE_OPTION("inviteOption", "Follow me. I know a place for your shop."),
        SETTLE_OPTION("settleOption", "Set up your shop here."),
        CANCEL_OPTION("cancelOption", "Stop following me."),
        BACK_OPTION("backOption", "Back."),
        INVITE_ACCEPTED("inviteAccepted", "Lead the way."),
        SETTLE_ACCEPTED("settleAccepted", "This will do. I'll set up shop here."),
        CANCEL_ACCEPTED("cancelAccepted", "All right."),
        ORDER_UNAVAILABLE("orderUnavailable", "I can't take that order."),
        PLACE_ALREADY_CHOSEN("placeAlreadyChosen", "I already have a place in mind."),
        WAITING_FOR_GUIDE("waitingForGuide", "I'm waiting for my guide."),
        UNSAFE("unsafe", "It's too dangerous right now. Ask me again when it's safe."),
        INVALID_ROOM("invalidRoom", "I need a covered room with enough open floor space."),
        NOT_INSIDE("notInside", "Let me follow you inside the room first."),
        TOO_DARK("tooDark", "The shop needs more light. I need block light {light} across the floor."),
        LOW_CEILING("lowCeiling", "I need enough open floor with at least {height} blocks of headroom."),
        MISSING_BED("missingBed", "I need a bed inside this room."),
        MISSING_BLOCK("missingBlock", "I still need {count} × {block} inside this room."),
        MISSING_GROUP("missingGroup", "I still need {count} × {block} inside this room (any matching block).");

        private final String key;
        private final String defaultText;

        Line(String key, String defaultText) {
            this.key = key;
            this.defaultText = defaultText;
        }
    }

    public static final MerchantDialogue DEFAULTS = new MerchantDialogue(Map.of());
    private static final Pattern PLACEHOLDER = Pattern.compile("(?<!\\{)\\{([a-zA-Z]+)\\}(?!\\})");

    private final Map<Line, String> overrides;

    private MerchantDialogue(Map<Line, String> overrides) {
        this.overrides = Map.copyOf(overrides);
    }

    static MerchantDialogue parse(JsonObject data) {
        var overrides = new EnumMap<Line, String>(Line.class);
        var fields = data.deepCopy();
        for (Line line : Line.values()) {
            var value = fields.remove(line.key);
            if (value == null) continue;
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("Expected text for dialogue." + line.key);
            String text = value.getAsString().strip();
            if (!text.isBlank() && !text.equals(line.defaultText)) overrides.put(line, text);
        }
        if (!fields.keySet().isEmpty()) throw new IllegalArgumentException("Unknown dialogue setting " + fields.keySet().iterator().next());
        return new MerchantDialogue(overrides);
    }

    static String defaultJson() {
        var data = new JsonObject();
        for (Line line : Line.values()) data.addProperty(line.key, line.defaultText);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(data);
    }

    public String text(Line line) {
        return overrides.getOrDefault(line, line.defaultText);
    }

    public Component message(Line line) {
        return Component.literal(text(line));
    }

    public Component format(Line line, Map<String, Component> arguments) {
        return formatText(text(line), arguments);
    }

    public Component format(Line line, Component fallback, Map<String, Component> arguments) {
        String custom = overrides.get(line);
        return custom == null ? fallback : formatText(custom, arguments);
    }

    private static Component formatText(String text, Map<String, Component> arguments) {
        var result = Component.empty();
        var placeholders = PLACEHOLDER.matcher(text);
        int cursor = 0;
        while (placeholders.find()) {
            Component value = arguments.get(placeholders.group(1));
            if (value == null) continue;
            result.append(text.substring(cursor, placeholders.start())).append(value);
            cursor = placeholders.end();
        }
        return result.append(text.substring(cursor));
    }
}
