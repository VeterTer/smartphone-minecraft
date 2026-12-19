package dev.minephone.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface PhoneRenderTargetAccess {
    @Mutable
    @Accessor("mainRenderTarget")
    void smartphone$mainTarget(RenderTarget target);
}
