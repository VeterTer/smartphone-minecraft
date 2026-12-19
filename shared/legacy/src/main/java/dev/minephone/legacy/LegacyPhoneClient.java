package dev.minephone.legacy;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minephone.client.PhoneClient;
import dev.minephone.network.ClientPackets;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = LegacyPhone.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class LegacyPhoneClient {
    private static final KeyMapping OPEN = new KeyMapping("key.smartphone.open",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G,"key.categories.smartphone");
    private static final KeyMapping ACCEPT = new KeyMapping("key.smartphone.accept",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_J,"key.categories.smartphone");
    private static final KeyMapping DECLINE = new KeyMapping("key.smartphone.decline",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_K,"key.categories.smartphone");
    private LegacyPhoneClient() {}

    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent event) {
        event.register(OPEN);event.register(ACCEPT);event.register(DECLINE);
        PhoneClient.keys(OPEN,ACCEPT,DECLINE);
        PhoneClient.setSender(packet -> {
            if (Minecraft.getInstance().getConnection() != null) LegacyPhone.send(packet);
        });
    }

    static void receive(byte[] packet) { ClientPackets.receive(packet); }

    @Mod.EventBusSubscriber(modid = LegacyPhone.ID, value = Dist.CLIENT)
    public static final class Events {
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            ClientPackets.tick();
            while(OPEN.consumeClick()) PhoneClient.toggle();
            while(ACCEPT.consumeClick()) PhoneClient.quickResponse(true);
            while(DECLINE.consumeClick()) PhoneClient.quickResponse(false);
        }
        @SubscribeEvent public static void hud(RenderGuiEvent.Post event) { PhoneClient.renderHud(event.getGuiGraphics()); }
        @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { ClientPackets.reset(); }
        @SubscribeEvent public static void join(ClientPlayerNetworkEvent.LoggingIn event) { ClientPackets.reset(); }
    }
}
