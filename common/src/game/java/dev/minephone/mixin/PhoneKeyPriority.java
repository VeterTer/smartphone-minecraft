package dev.minephone.mixin;

import dev.minephone.client.PhoneClient;
import dev.minephone.client.PhoneCallMovement;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** G is also the stock Simple Voice Chat group key; resolve it only in the unoccupied world view. */
@Mixin(KeyboardHandler.class)
abstract class PhoneKeyPriority {
    @Inject(method="keyPress",at=@At("HEAD"),cancellable=true)
    private void smartphone$phoneKey(long window,int key,int scan,int action,int modifiers,CallbackInfo ci){
        var mc=Minecraft.getInstance();
        if(window!=mc.getWindow().getWindow())return;
        PhoneCallMovement.keyboardEvent(scan,action);
        if(mc.player==null||mc.level==null||!PhoneClient.isToggleKey(key,scan))return;
        // A held toggle must not bounce between the world and the phone through KeyMapping clicks.
        if(action==GLFW.GLFW_REPEAT&&(mc.screen==null||PhoneClient.focusedMedia())){ci.cancel();return;}
        if(mc.screen!=null||modifiers!=0||action!=GLFW.GLFW_PRESS)return;
        PhoneClient.toggle();
        ci.cancel();
    }
}
