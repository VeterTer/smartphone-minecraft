package dev.minephone.legacy;

import dev.minephone.PhoneServer;
import dev.minephone.network.FragmentCodec;
import dev.minephone.network.GamePackets;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

@Mod(LegacyPhone.ID)
public final class LegacyPhone {
    public static final String ID = "smartphone";
    private static final String VERSION = "4";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ID, "frames"), () -> VERSION, VERSION::equals, VERSION::equals);

    record Up(byte[] frame) {}
    record Down(byte[] frame) {}

    public LegacyPhone() {
        CHANNEL.messageBuilder(Up.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((msg, buf) -> buf.writeBytes(msg.frame()))
                .decoder(buf -> new Up(GamePackets.read(buf)))
                .consumerMainThread((msg, ctx) -> {
                    ServerPlayer sender = ctx.get().getSender();
                    if (sender != null) GamePackets.serverFrame(sender,msg.frame());
                    ctx.get().setPacketHandled(true);
                }).add();
        CHANNEL.messageBuilder(Down.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((msg, buf) -> buf.writeBytes(msg.frame()))
                .decoder(buf -> new Down(GamePackets.read(buf)))
                .consumerMainThread((msg, ctx) -> {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,() -> () -> LegacyPhoneClient.receive(msg.frame()));
                    ctx.get().setPacketHandled(true);
                }).add();
        PhoneServer.setSender((player,packet) -> FragmentCodec.send(packet,
                frame -> CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new Down(frame))));
    }

    static void send(byte[] packet) {
        FragmentCodec.send(packet, frame -> CHANNEL.sendToServer(new Up(frame)));
    }

    @Mod.EventBusSubscriber(modid = ID)
    public static final class Lifecycle {
        @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
            if (event.phase == TickEvent.Phase.END) GamePackets.tick(event.getServer());
        }

        @SubscribeEvent public static void join(PlayerEvent.PlayerLoggedInEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) PhoneServer.join(player);
        }

        @SubscribeEvent public static void leave(PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) GamePackets.leave(player);
        }

        @SubscribeEvent public static void start(ServerStartedEvent event) { PhoneServer.start(event.getServer()); }

        @SubscribeEvent public static void stop(ServerStoppingEvent event) { GamePackets.stop(event.getServer()); }
    }
}
