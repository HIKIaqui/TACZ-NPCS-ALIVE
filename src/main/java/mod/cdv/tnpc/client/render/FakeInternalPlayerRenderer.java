// Reconstructed from TacZ: NPCs 2.1.0 using CFR 0.152. Original author: Corbin Smith.
package mod.cdv.tnpc.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import mod.cdv.tnpc.client.FakePlayer;
import mod.cdv.tnpc.client.render.AutoGunOperatorRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

public class FakeInternalPlayerRenderer
extends PlayerRenderer {
    final AutoGunOperatorRenderer link;

    public FakeInternalPlayerRenderer(EntityRendererProvider.Context p_174557_, boolean p_174558_, AutoGunOperatorRenderer link) {
        super(p_174557_, p_174558_);
        this.model = new NpcPlayerModel(
            p_174557_.bakeLayer(p_174558_ ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), p_174558_);
        this.link = link;
    }

    @Override
    protected void setupRotations(AbstractClientPlayer entity, PoseStack poseStack, float ageInTicks,
                                  float rotationYaw, float partialTick, float scale) {
        super.setupRotations(entity, poseStack, ageInTicks, rotationYaw, partialTick, scale);
        if (entity instanceof FakePlayer npc && npc.link.isSittingAtRest()) {
            poseStack.translate(0, -0.6, 0);
        }
    }

    protected boolean shouldShowName(AbstractClientPlayer p_115333_) {
        if (p_115333_ instanceof FakePlayer) {
            FakePlayer plr = (FakePlayer)p_115333_;
            return this.link.shouldShowName(plr.link);
        }
        return false;
    }
    private static final class NpcPlayerModel extends PlayerModel<AbstractClientPlayer> {
        private NpcPlayerModel(ModelPart root, boolean slim) {
            super(root, slim);
        }

        @Override
        public void setupAnim(AbstractClientPlayer entity, float limbSwing, float limbSwingAmount,
                              float ageInTicks, float netHeadYaw, float headPitch) {
            if (entity instanceof FakePlayer npc && npc.link.isSittingAtRest()) this.riding = true;
            super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            if (!(entity instanceof FakePlayer npc) || !npc.eatingAtRest()) return;

            boolean left = entity.getMainArm() == HumanoidArm.RIGHT;
            ModelPart arm = left ? this.leftArm : this.rightArm;
            float useTicks = npc.getTicksUsingItem() + ageInTicks - entity.tickCount;
            float lift = Mth.clamp(useTicks / 4.0F, 0.0F, 1.0F);
            // Match the rhythm of the item-use bites while the NPC holds the food near its mouth.
            float chewing = Math.abs(Mth.cos(useTicks * Mth.PI / 4.0F)) * 0.1F;
            arm.xRot = Mth.lerp(lift, arm.xRot, -1.95F + this.head.xRot * 0.4F + chewing);
            arm.yRot = Mth.lerp(lift, arm.yRot, (left ? 0.42F : -0.42F) + this.head.yRot * 0.3F);
            arm.zRot = Mth.lerp(lift, arm.zRot, 0.0F);
            (left ? this.leftSleeve : this.rightSleeve).copyFrom(arm);
        }
    }
}

