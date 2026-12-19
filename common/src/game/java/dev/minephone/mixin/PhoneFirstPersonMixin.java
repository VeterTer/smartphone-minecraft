package dev.minephone.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.minephone.client.PhoneDisplay;
import dev.minephone.client.PhoneModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public abstract class PhoneFirstPersonMixin {
    @Inject(method="renderArmWithItem",at=@At("HEAD"),cancellable=true)
    private void minephone$hideLeftStack(AbstractClientPlayer player,float partial,float pitch,InteractionHand hand,float swing,
                                       ItemStack item,float equipped,PoseStack pose,MultiBufferSource out,int light,CallbackInfo ci) {
        if(PhoneDisplay.captureSuppressed()||player.isInvisible()||PhoneDisplay.raised(player.getUUID())<.002f)return;
        HumanoidArm arm=hand==InteractionHand.MAIN_HAND?player.getMainArm():player.getMainArm().getOpposite();
        if(arm==HumanoidArm.LEFT)ci.cancel();
    }

    @Inject(method="renderMapHand",at=@At("HEAD"),cancellable=true)
    private void minephone$hideMapArm(PoseStack pose,MultiBufferSource buffers,int light,HumanoidArm arm,CallbackInfo ci){
        var player=Minecraft.getInstance().player;
        if(arm==HumanoidArm.LEFT&&player!=null&&!PhoneDisplay.captureSuppressed()&&PhoneDisplay.raised(player.getUUID())>.025f)
            ci.cancel();
    }

    @Inject(method="renderHandsWithItems",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;endBatch()V"))
    private void minephone$leftHand(float partial,PoseStack pose,MultiBufferSource.BufferSource out,LocalPlayer player,
                                    int light,CallbackInfo ci) {
        if(PhoneDisplay.captureSuppressed()||player.isInvisible())return;
        float progress=PhoneDisplay.raised(player.getUUID());
        if(progress<.002f)return;
        float sway=(float)Math.sin((player.tickCount+partial)*.34f)*Math.min(.8f,40f*(float)player.getDeltaMovement().horizontalDistanceSqr());
        var grip=PhoneDisplay.grip(pose,progress,sway);
        pose.pushPose();
        try {
            var renderer=Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player);
            if(renderer instanceof PlayerRenderer playerRenderer){
                boolean slim="slim".equals(player.getModelName());
                // Support the handset from below, with the hand kept behind the lower bezel.
                Vector3f palm=new Matrix4f().translate(grip.position())
                        .rotate(grip.rotation())
                        .scale(grip.resize())
                        .transformPosition(new Vector3f(-.094f,-.270f,slim?-.104f:-.115f));
                // The skin's three-pixel-wide face is normal to model Z (the side face is four).
                // Point that face towards the eye while the sleeve extends down/left, away from the glass.
                var arm=new Vector3f(.52f,.66f,-.54f).normalize();
                var face=grip.rotation().transform(new Vector3f(0,0,1));
                var width=new Vector3f(arm).cross(face).normalize();
                face.set(width).cross(arm);
                var rotation=new Quaternionf().setFromNormalized(
                        new Matrix3f().setColumn(0,width).setColumn(1,arm).setColumn(2,face));
                pose.translate(palm.x,palm.y,palm.z);
                pose.mulPose(rotation);
                // Vanilla PlayerModel left-arm pivot: x=5 and y=2.5/2; cuboid ends at local y=10.
                pose.translate(-(slim?5.5f:6f)/16f,-(slim?12.5f:12f)/16f,0);
                playerRenderer.renderLeftHand(pose,out,light,player);
            }
        } finally {pose.popPose();}
        pose.pushPose();
        try {
            pose.translate(grip.position().x,grip.position().y,grip.position().z);
            pose.mulPose(grip.rotation());
            pose.scale(grip.resize(),grip.resize(),grip.resize());
            PhoneDisplay.mark(pose);
            PhoneModel.draw(pose,out,light,true);
        } finally {pose.popPose();}
    }
}
