package dev.minephone.mixin;

import dev.minephone.client.PhoneMedia;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class PhoneSelfieVisibilityMixin {
    /** Only our own visible avatar in the auxiliary front view may skip entity frustum culling. */
    @Inject(method="shouldRender",at=@At("HEAD"),cancellable=true)
    private void smartphone$keepSelfieSubject(Entity entity,Frustum frustum,double x,double y,double z,
            CallbackInfoReturnable<Boolean> result){
        if(!PhoneMedia.isSelfiePass())return;
        var player=Minecraft.getInstance().player;
        if(player!=null&&entity==player&&!player.isSpectator()&&!player.isInvisible())result.setReturnValue(true);
    }
}
