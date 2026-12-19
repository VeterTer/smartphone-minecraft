package dev.minephone.mixin;

import dev.minephone.client.PhoneDisplay;
import dev.minephone.client.PhoneMedia;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidModel.class)
public abstract class PhoneArmPoseMixin {
    @Shadow @Final public ModelPart leftArm;
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void minephone$leftArm(LivingEntity entity,float stride,float distance,float age,float yaw,float pitch,CallbackInfo ci) {
        if(!(entity instanceof AbstractClientPlayer player)||PhoneDisplay.captureSuppressed()
                ||(PhoneMedia.compatibilitySelfie()&&player==Minecraft.getInstance().player))return;
        float t=PhoneDisplay.raised(player.getUUID());
        if(t<=0)return;
        leftArm.xRot+=(-1.23f + pitch*.0035f-leftArm.xRot)*t;
        leftArm.yRot+=(.12f-leftArm.yRot)*t;
        leftArm.zRot+=(-.12f-leftArm.zRot)*t;
    }
}
