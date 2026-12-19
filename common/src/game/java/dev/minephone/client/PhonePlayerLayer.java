package dev.minephone.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;

public final class PhonePlayerLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    public PhonePlayerLayer(RenderLayerParent<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> parent) {super(parent);}

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
            float limbSwing, float limbSwingAmount, float partialTick, float age, float headYaw, float headPitch) {
        if(player.isInvisible()||PhoneDisplay.captureSuppressed()
                ||(PhoneMedia.compatibilitySelfie()&&player==Minecraft.getInstance().player))return;
        float raised=PhoneDisplay.raised(player.getUUID());
        if(raised<.025f)return;
        pose.pushPose();
        try {
            getParentModel().leftArm.translateAndRotate(pose);
            // The inverted model bottom meets the wrist end (Y ≈ .75) instead of
            // floating forward of the hand. Align Alex's offset palm separately.
            pose.translate("slim".equals(player.getModelName())?.03125f:.06f,.625f,.018f);
            pose.mulPose(Axis.XP.rotationDegrees(-52+(1-raised)*31));
            pose.mulPose(Axis.ZP.rotationDegrees(180));
            pose.scale(.69f,.69f,.69f);
            PhoneModel.draw(pose,buffers,light);
        } finally {pose.popPose();}
    }
}
