package dev.minephone.fabric;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minephone.client.PhoneClient;
import dev.minephone.network.ClientPackets;
import dev.minephone.network.FragmentCodec;
import dev.minephone.network.GamePackets;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

public final class FabricPhoneClient implements ClientModInitializer {
    @Override public void onInitializeClient() {
        KeyMapping open = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.smartphone.open",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G,"key.categories.smartphone"));
        KeyMapping accept = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.smartphone.accept",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_J,"key.categories.smartphone"));
        KeyMapping decline = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.smartphone.decline",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_K,"key.categories.smartphone"));
        PhoneClient.keys(open,accept,decline);
        PhoneClient.setSender(packet -> {
            if (!ClientPlayNetworking.canSend(FabricPhone.CHANNEL)) return;
            FragmentCodec.send(packet,frame ->
                    ClientPlayNetworking.send(FabricPhone.CHANNEL,FabricPhone.wire(frame)));
        });
        ClientPlayNetworking.registerGlobalReceiver(FabricPhone.CHANNEL, (client,handler,buffer,response) -> {
            byte[] frame = GamePackets.read(buffer);
            if (frame.length != 0) client.execute(() -> {
                if (client.getConnection() == handler) ClientPackets.receive(frame);
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client) -> client.execute(ClientPackets::reset));
        ClientPlayConnectionEvents.JOIN.register((handler,sender,client) -> client.execute(ClientPackets::reset));
        HudRenderCallback.EVENT.register((graphics,delta)->PhoneClient.renderHud(graphics));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ClientPackets.tick();
            while(open.consumeClick()) PhoneClient.toggle();
            while(accept.consumeClick()) PhoneClient.quickResponse(true);
            while(decline.consumeClick()) PhoneClient.quickResponse(false);
        });
    }
}
