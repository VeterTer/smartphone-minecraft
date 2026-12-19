package dev.minephone.mixin;

import dev.minephone.client.PhoneCameraInput;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class PhoneCameraFocusMixin {
    @Inject(method="setWindowActive(Z)V",at=@At("TAIL"))
    private void smartphone$cameraFocus(boolean active,CallbackInfo ci){
        if(!active)PhoneCameraInput.suspend();
    }

    @Inject(method="resizeDisplay()V",at=@At("HEAD"))
    private void smartphone$cameraResize(CallbackInfo ci){
        // Reacquire on the next Screen update, on the new window dimensions.
        PhoneCameraInput.suspend();
    }
}
