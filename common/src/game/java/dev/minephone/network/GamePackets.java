package dev.minephone.network;

import dev.minephone.PhoneServer;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Game-thread endpoint shared by legacy Forge and Fabric. */
public final class GamePackets {
    private static final Map<ServerPlayer, FragmentCodec.Assembly> INCOMING = new IdentityHashMap<>();
    private GamePackets() {}

    public static byte[] read(FriendlyByteBuf buffer) {
        int size = buffer.readableBytes();
        if (size <= 5 || size > FragmentCodec.FRAME_LIMIT) {
            buffer.skipBytes(size);
            return new byte[0];
        }
        var bytes = new byte[size];
        buffer.readBytes(bytes);
        return bytes;
    }

    public static void serverFrame(ServerPlayer player, byte[] bytes) {
        if (bytes.length == 0 || player.getServer() == null
                || player.getServer().getPlayerList().getPlayer(player.getUUID()) != player) return;
        byte[] complete = INCOMING.computeIfAbsent(player, p -> new FragmentCodec.Assembly()).accept(bytes);
        if (complete != null) PhoneServer.receive(player,complete);
    }

    public static void leave(ServerPlayer player) {
        INCOMING.remove(player);
        PhoneServer.leave(player);
    }

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 == 0) {
            long now = System.nanoTime();
            INCOMING.values().forEach(a -> a.reap(now));
        }
        PhoneServer.tick(server);
    }

    public static void stop(MinecraftServer server) {
        INCOMING.entrySet().removeIf(e -> e.getKey().getServer() == server);
        PhoneServer.stop(server);
    }
}
