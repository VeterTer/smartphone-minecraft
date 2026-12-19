package dev.minephone.voice;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerLevel;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.packets.MicrophonePacket;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Forwards the original Opus data through Simple Voice Chat. No recording or custom socket. */
@ForgeVoicechatPlugin
public final class PhoneVoicePlugin implements VoicechatPlugin {
    static final String CALL_CATEGORY = "smartphone_call";
    private volatile boolean privateCategoryRegistered;
    // Used only within the PhoneVoice lock. Each talker has one direct channel and up to two speaker locations.
    private final Map<UUID, Streams> streams = new HashMap<>();

    private static final class Streams {
        StaticAudioChannel direct;
        Object directLevel;
        final Map<UUID, SpeakerStream> speakers = new HashMap<>();
    }

    private record SpeakerStream(LocationalAudioChannel channel, Object world) {}
    private record Anchor(UUID owner, ServerLevel level, Object world, Position position) {
        static Anchor of(VoicechatConnection connection, boolean enabled) {
            if (!enabled || !connected(connection)) return null;
            ServerPlayer player = connection.getPlayer();
            ServerLevel level = player.getServerLevel();
            return new Anchor(player.getUuid(), level, level.getServerLevel(), player.getPosition());
        }
    }

    @Override
    public String getPluginId() {
        return "smartphone";
    }

    @Override
    public void registerEvents(EventRegistration events) {
        events.registerEvent(VoicechatServerStartedEvent.class, event -> {
            VoicechatServerApi api = event.getVoicechat();
            privateCategoryRegistered = registerCallCategory(api);
            PhoneVoice.install(id -> connected(api.getConnectionOf(id)), streams::remove);
        });
        events.registerEvent(VoicechatServerStoppedEvent.class, event -> PhoneVoice.shutdown());
        events.registerEvent(PlayerDisconnectedEvent.class, event -> PhoneVoice.connectionLost(event.getPlayerUuid()));
        events.registerEvent(MicrophonePacketEvent.class, this::handleMicrophone);
        events.registerEvent(OpenALSoundEvent.Post.class, this::adjustReceivedVolume);
    }

    private boolean registerCallCategory(VoicechatServerApi api) {
        try {
            api.registerVolumeCategory(api.volumeCategoryBuilder()
                    .setId(CALL_CATEGORY).setName("SmartPhone calls")
                    .setDescription("Private voice received through SmartPhone").build());
            return true;
        } catch (RuntimeException failure) {
            System.getLogger(PhoneVoicePlugin.class.getName()).log(System.Logger.Level.WARNING,
                    "Cannot register SmartPhone call audio category; keeping standard call playback.");
            return false;
        }
    }

    private void adjustReceivedVolume(OpenALSoundEvent.Post event) {
        float scale = PhoneVoice.callVolume();
        if (scale != 1F && CALL_CATEGORY.equals(event.getCategory()) && event.getChannelId() != null) {
            int source = event.getSource();
            if (source > 0) PhoneCallGain.apply(source, scale);
        }
    }

    private void handleMicrophone(MicrophonePacketEvent event) {
        VoicechatConnection sender = event.getSenderConnection();
        if (sender == null || event.isCancelled()) return;
        UUID senderId = sender.getPlayer().getUuid();
        // Fetch and forward only after cancelling the ordinary group/proximity route.
        PhoneVoice.route(senderId, event::cancel, delivery -> {
            try {
                forward(event.getVoicechat(), event.getPacket(), delivery);
            } catch (RuntimeException unavailable) {
                // A failed recipient, despawn or malformed frame must not expose public voice.
            }
        });
    }

    private void forward(VoicechatServerApi api, MicrophonePacket packet, PhoneVoice.Delivery route) {
        VoicechatConnection receiver = api.getConnectionOf(route.receiver());
        if (!connected(receiver)) return;
        var phone = receiver.getPlayer();
        var level = phone.getServerLevel();
        Object world = level.getServerLevel();
        Streams stream = streams.computeIfAbsent(route.sender(), ignored -> new Streams());
        if (stream.direct == null || stream.direct.isClosed() || stream.directLevel != world) {
            UUID id = stream.direct == null ? route.privateChannel() : UUID.randomUUID();
            stream.direct = api.createStaticAudioChannel(id, level, receiver);
            if (stream.direct != null && privateCategoryRegistered) stream.direct.setCategory(CALL_CATEGORY);
            stream.directLevel = world;
        }
        if (stream.direct == null) return;
        stream.direct.send(packet);
        float radius = (float) Math.min(route.speakerRadius(), api.getVoiceChatDistance());
        if (!Float.isFinite(radius) || radius <= 0 || (!route.senderSpeaker() && !route.receiverSpeaker())) return;
        Anchor nearSender = Anchor.of(api.getConnectionOf(route.sender()), route.senderSpeaker());
        Anchor nearReceiver = Anchor.of(receiver, route.receiverSpeaker());
        if (nearSender != null) broadcast(api, packet, stream, route, nearSender, nearReceiver, radius);
        if (nearReceiver != null) broadcast(api, packet, stream, route, nearReceiver, nearSender, radius);
    }

    private void broadcast(VoicechatServerApi api, MicrophonePacket packet, Streams stream, PhoneVoice.Delivery route,
                           Anchor anchor, Anchor alternative, float radius) {
        SpeakerStream current = stream.speakers.get(anchor.owner());
        if (current == null || current.world() != anchor.world() || current.channel().isClosed()) {
            // Use a fresh stream ID on dimension change or closure; never replay a previous sequence.
            LocationalAudioChannel channel = api.createLocationalAudioChannel(UUID.randomUUID(), anchor.level(), anchor.position());
            if (channel == null) return;
            current = new SpeakerStream(channel, anchor.world());
            stream.speakers.put(anchor.owner(), current);
        }
        LocationalAudioChannel channel = current.channel();
        channel.updateLocation(anchor.position());
        channel.setDistance(radius);
        channel.setFilter(target -> {
            UUID id = target.getUuid();
            if (id.equals(route.sender()) || id.equals(route.receiver())
                    || target.getServerLevel().getServerLevel() != anchor.world()) return false;
            Position targetPosition = target.getPosition();
            double distance = squaredDistance(anchor.position(), targetPosition);
            if (!(distance <= radius * radius)) return false;
            if (alternative != null && alternative.world() == anchor.world()) {
                double otherDistance = squaredDistance(alternative.position(), targetPosition);
                // Choose only one source for a listener where the two speaker radii overlap.
                // UUID ties choose the same physical phone for both directions.
                if (otherDistance < distance || (otherDistance == distance
                        && alternative.owner().compareTo(anchor.owner()) < 0)) return false;
            }
            return connected(api.getConnectionOf(id));
        });
        channel.send(packet);
    }

    private static double squaredDistance(Position a, Position b) {
        double dx = a.getX() - b.getX(), dy = a.getY() - b.getY(), dz = a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean connected(VoicechatConnection connection) {
        return connection != null && connection.isInstalled() && connection.isConnected() && !connection.isDisabled();
    }
}
