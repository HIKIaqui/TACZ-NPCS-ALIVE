package mod.cdv.tnpc.client.config;

import mod.cdv.tnpc.TNPC;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = TNPC.MODID, dist = Dist.CLIENT)
public final class NpcConfigClient {
    public NpcConfigClient(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class,
            (IConfigScreenFactory) (mod, parent) -> new NpcToggleScreen(parent));
    }
}
