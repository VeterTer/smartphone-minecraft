package dev.minephone.mixin;

import dev.minephone.client.PhoneMedia;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class PhoneCameraSurfaceMixin {
    @Inject(method="resizeDisplay",at=@At("TAIL"))
    private void smartphone$revisionOnMainFramebufferResize(CallbackInfo ci){
        PhoneMedia.framebufferResized();
    }
}
