package dev.minephone.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the configured key without modifying or forwarding Minecraft key events. */
@Mixin(KeyMapping.class)
public interface PhoneMovementKeyAccess {
    @Accessor("key")
    InputConstants.Key smartphone$movementKey();
}
