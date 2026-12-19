package dev.minephone.mixin;

import dev.minephone.client.PhonePlayerLayer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
public abstract class PhonePlayerRendererMixin extends LivingEntityRenderer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    protected PhonePlayerRendererMixin(EntityRendererProvider.Context context,PlayerModel<AbstractClientPlayer> model,float shadow) {
        super(context,model,shadow);
    }
    @Inject(method="<init>",at=@At("TAIL"))
    private void minephone$register(EntityRendererProvider.Context context,boolean slim,CallbackInfo ci) {
        addLayer(new PhonePlayerLayer(this));
    }
}
