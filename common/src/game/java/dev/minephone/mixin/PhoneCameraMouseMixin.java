package dev.minephone.mixin;

import dev.minephone.client.PhoneCameraInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class PhoneCameraMouseMixin {
    @Shadow private boolean isLeftPressed;
    @Shadow private boolean isMiddlePressed;
    @Shadow private boolean isRightPressed;
    @Shadow private int fakeRightMouse;
    @Shadow private int activeButton;
    @Shadow private int clickDepth;

    @Redirect(method="grabMouse()V",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void smartphone$leavePhoneScreenOpen(Minecraft client,Screen next){
        if(!PhoneCameraInput.preservingScreen()) {
            client.setScreen(next);
            return;
        }
        // Opening Camera can occur while the launcher click is held. Do not retain native dragging.
        isLeftPressed=isMiddlePressed=isRightPressed=false;
        fakeRightMouse=clickDepth=0;
        activeButton=-1;
    }

    @Inject(method="onPress(JIII)V",at=@At("HEAD"),cancellable=true)
    private void smartphone$cameraButton(long window,int button,int action,int modifiers,CallbackInfo ci){
        if(PhoneCameraInput.mouseButton(window,button,action))ci.cancel();
    }

    @Inject(method="onScroll(JDD)V",at=@At("HEAD"),cancellable=true)
    private void smartphone$cameraScroll(long window,double horizontal,double vertical,CallbackInfo ci){
        if(PhoneCameraInput.scroll(window,vertical))ci.cancel();
    }
}
