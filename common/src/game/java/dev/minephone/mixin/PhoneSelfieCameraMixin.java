package dev.minephone.mixin;

import dev.minephone.client.PhoneMedia;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class PhoneSelfieCameraMixin {
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;

    // Unlike the gameplay Camera, the auxiliary lens is not advanced by normal game ticks.
    @Inject(method="setup",at=@At("HEAD"))
    private void smartphone$initAuxiliaryEye(BlockGetter level, Entity entity, boolean detached,
            boolean mirrored,float delta,CallbackInfo ci){
        if(PhoneMedia.inCameraPass())eyeHeight=eyeHeightOld=entity.getEyeHeight();
    }

    @ModifyArg(method="setup",at=@At(value="INVOKE",target="Lnet/minecraft/client/Camera;getMaxZoom(D)D"),index=0,require=0)
    private double smartphone$phoneLens(double original){
        return PhoneMedia.isSelfiePass()?1.8d:original;
    }
}
