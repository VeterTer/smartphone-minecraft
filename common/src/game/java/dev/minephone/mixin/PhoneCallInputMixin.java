package dev.minephone.mixin;

import dev.minephone.client.PhoneCallMovement;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class PhoneCallInputMixin extends Input {
    @Inject(method="tick(ZF)V", at=@At("TAIL"))
    private void smartphone$walkWhileCalling(boolean slowDown, float slowDownFactor, CallbackInfo ci) {
        var movement = PhoneCallMovement.sample();
        if (movement == null) return;
        up = movement.up();
        down = movement.down();
        left = movement.left();
        right = movement.right();
        jumping = movement.jump();
        shiftKeyDown = movement.sneak();
        float multiplier = slowDown ? slowDownFactor : 1f;
        forwardImpulse = movement.forward(multiplier);
        leftImpulse = movement.strafe(multiplier);
    }
}
