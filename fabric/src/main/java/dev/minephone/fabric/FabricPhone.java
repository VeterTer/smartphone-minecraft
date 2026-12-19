package dev.minephone.fabric;

import dev.minephone.PhoneServer;
import dev.minephone.network.FragmentCodec;
import dev.minephone.network.GamePackets;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.FriendlyByteBuf;

public final class FabricPhone implements ModInitializer {
    static final ResourceLocation CHANNEL = new ResourceLocation("smartphone", "frames_v4");

    static FriendlyByteBuf wire(byte[] frame) {
        var buf = PacketByteBufs.create();
        buf.writeBytes(frame);
        return buf;
    }

    @Override public void onInitialize() {
        PhoneServer.setSender((player, packet) -> {
            if (!ServerPlayNetworking.canSend(player, CHANNEL)) return;
            FragmentCodec.send(packet, frame -> ServerPlayNetworking.send(player,CHANNEL,wire(frame)));
        });
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL,(server,player,handler,buffer,response) -> {
            byte[] frame = GamePackets.read(buffer);
            if (frame.length != 0) server.execute(() -> GamePackets.serverFrame(player,frame));
        });
        ServerTickEvents.END_SERVER_TICK.register(GamePackets::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> PhoneServer.join(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server) -> GamePackets.leave(handler.player));
        ServerLifecycleEvents.SERVER_STARTED.register(PhoneServer::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(GamePackets::stop);
    }
}
