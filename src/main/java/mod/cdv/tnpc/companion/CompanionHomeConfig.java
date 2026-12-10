package mod.cdv.tnpc.companion;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import mod.cdv.tnpc.data.DefaultConfigJson;
import net.minecraft.server.MinecraftServer;

public final class CompanionHomeConfig {
    public record Settings(int minimumFloorBlocks, int maximumFloorBlocks) {}
    private static final Settings DEFAULTS = parse(DefaultConfigJson.FOLLOWER_HOMES, new Settings(25, 512));
    private static Settings current = DEFAULTS;

    private CompanionHomeConfig() {}

    public static Settings settings() { return current; }

    public static boolean load(MinecraftServer server) {
        var path = server.getServerDirectory().resolve("config/tacznpc_follower_homes.json");
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, DefaultConfigJson.FOLLOWER_HOMES);
            }
            current = parse(Files.readString(path), DEFAULTS);
            return true;
        } catch (Exception failure) {
            LogUtils.getLogger().error("Could not load {}; keeping previous follower home settings", path, failure);
            return false;
        }
    }
    private static Settings parse(String input, Settings defaults) {
        var json = JsonParser.parseString(input).getAsJsonObject();
        int min = json.has("minimumFloorBlocks") ? json.get("minimumFloorBlocks").getAsBigDecimal().intValueExact()
            : defaults.minimumFloorBlocks();
        int max = json.has("maximumFloorBlocks") ? json.get("maximumFloorBlocks").getAsBigDecimal().intValueExact()
            : defaults.maximumFloorBlocks();
        if (min < 1 || min > max || Integer.bitCount(max) != 1)
            throw new IllegalArgumentException("Invalid follower home floor limits");
        return new Settings(min, max);
    }

}
