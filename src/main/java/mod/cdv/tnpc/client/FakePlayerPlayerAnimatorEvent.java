// Reconstructed from TacZ: NPCs 2.1.0 using CFR 0.152. Original author: Corbin Smith.
package mod.cdv.tnpc.client;

import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import mod.cdv.tnpc.client.render.AutoGunOperatorRenderer;

public final class FakePlayerPlayerAnimatorEvent {
    public static void animateTick() {
        var entries = AutoGunOperatorRenderer.fakePlayerCache.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (entry.getKey().isRemoved()) {
                entries.remove();
                continue;
            }
            FakePlayer plr = entry.getValue();
            double dx = plr.link.getX() - plr.link.xo;
            double dz = plr.link.getZ() - plr.link.zo;
            float movement = (float)Math.sqrt(dx * dx + dz * dz) * 4.0f;
            movement = Math.min(movement, 1.0f);
            plr.walkAnimation.update(movement, 0.2f);
            PlayerAnimationAccess.getPlayerAnimLayer(plr).tick();
        }
    }
}

