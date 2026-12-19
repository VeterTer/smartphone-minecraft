package dev.minephone.network;

import dev.minephone.client.PhoneClient;
import net.minecraft.client.Minecraft;

/** Client game-thread frame consumer. Never load from a dedicated server path. */
public final class ClientPackets {
    private static FragmentCodec.Assembly incoming = new FragmentCodec.Assembly();
    private ClientPackets() {}

    public static void receive(byte[] frame) {
        if (frame.length == 0 || Minecraft.getInstance().getConnection() == null) return;
        byte[] packet = incoming.accept(frame);
        if (packet != null) PhoneClient.receive(packet);
    }

    public static void tick() {
        incoming.reap(System.nanoTime());
        PhoneClient.tick();
    }

    public static void reset() {
        incoming = new FragmentCodec.Assembly();
        PhoneClient.disconnect();
    }
}
