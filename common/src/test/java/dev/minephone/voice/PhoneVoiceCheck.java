package dev.minephone.voice;

import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerLevel;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.VolumeCategory;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel;
import de.maxhenkel.voicechat.api.events.Event;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.packets.MicrophonePacket;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.concurrent.atomic.AtomicReference;

/** No real users or microphones: exercises the plugin's public voice API event subscriptions. */
public final class PhoneVoiceCheck {
    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static <T> T mock(Class<T> type, BiFunction<String, Object[], Object> answer) {
        return mockSelf(type, (self, method, arguments) -> answer.apply(method, arguments));
    }

    @FunctionalInterface private interface Reply {
        Object call(Object self, String method, Object[] arguments);
    }

    private static <T> T mockSelf(Class<T> type, Reply answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> answer.call(self, method.getName(), args)));
    }

    private static final class Events implements EventRegistration {
        final Map<Class<?>, Consumer<?>> events = new HashMap<>();
        @Override public <T extends Event> void registerEvent(Class<T> type, Consumer<T> action, int priority) {
            events.put(type, action);
        }

        @SuppressWarnings("unchecked")
        <T extends Event> void send(Class<T> type, T event) {
            ((Consumer<T>) events.get(type)).accept(event);
        }
    }

    private record SpeakerFrame(UUID listener, double sourceX, Object world) {}

    private static Position x(double value) {
        return mock(Position.class, (method, input) -> method.equals("getX") ? value : 0.0);
    }

    public static void main(String[] args) throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), bystander = UUID.randomUUID();
        UUID onlyA = UUID.randomUUID(), onlyB = UUID.randomUUID(), tooFar = UUID.randomUUID();
        UUID otherWorld = UUID.randomUUID(), disconnected = UUID.randomUUID();
        Map<UUID, Position> positions = new HashMap<>();
        positions.put(a, x(0));
        positions.put(b, x(12));
        positions.put(onlyA, x(-8));
        positions.put(onlyB, x(20));
        positions.put(bystander, x(7));
        positions.put(tooFar, x(21));
        positions.put(otherWorld, x(7));
        positions.put(disconnected, x(7));
        Object worldIdentity = new Object();
        ServerLevel level = mock(ServerLevel.class, (method, input) -> worldIdentity);
        Object wrongWorldIdentity = new Object();
        ServerLevel wrongLevel = mock(ServerLevel.class, (method, input) -> wrongWorldIdentity);
        List<UUID> direct = new ArrayList<>(), channelIds = new ArrayList<>();
        List<SpeakerFrame> nearby = new ArrayList<>();
        Map<UUID, VoicechatConnection> connections = new HashMap<>();
        Map<UUID, ServerLevel> levels = new HashMap<>();
        levels.put(otherWorld, wrongLevel);
        for (UUID id : List.of(a, b, bystander, onlyA, onlyB, tooFar, otherWorld, disconnected)) {
            var player = mock(ServerPlayer.class, (method, input) -> switch (method) {
                case "getUuid" -> id;
                case "getPosition" -> positions.get(id);
                case "getServerLevel" -> levels.getOrDefault(id, level);
                default -> null;
            });
            connections.put(id, mock(VoicechatConnection.class, (method, input) -> switch (method) {
                case "isInstalled" -> true;
                case "isConnected" -> !id.equals(disconnected);
                case "isDisabled" -> false;
                case "getPlayer" -> player;
                default -> null;
            }));
        }

        List<String> registeredCategories = new ArrayList<>(), directCategories = new ArrayList<>();
        VoicechatServerApi api = mock(VoicechatServerApi.class, (method, input) -> switch (method) {
            case "getConnectionOf" -> connections.get(input[0]);
            case "getVoiceChatDistance" -> 48.0;
            case "volumeCategoryBuilder" -> {
                AtomicReference<String> id = new AtomicReference<>();
                yield mockSelf(VolumeCategory.Builder.class, (self, action, args1) -> switch (action) {
                    case "setId" -> { id.set((String) args1[0]); yield self; }
                    case "build" -> mock(VolumeCategory.class, (key, unused) -> key.equals("getId") ? id.get() : null);
                    default -> self;
                });
            }
            case "registerVolumeCategory" -> {
                registeredCategories.add(((VolumeCategory) input[0]).getId()); yield null;
            }
            case "createStaticAudioChannel" -> {
                channelIds.add((UUID) input[0]);
                UUID target = ((VoicechatConnection) input[2]).getPlayer().getUuid();
                yield mock(StaticAudioChannel.class, (action, args1) -> switch (action) {
                    case "isClosed" -> false;
                    case "send" -> { direct.add(target); yield null; }
                    case "setCategory" -> { directCategories.add((String) args1[0]); yield null; }
                    default -> null;
                });
            }
            case "createLocationalAudioChannel" -> {
                channelIds.add((UUID) input[0]);
                var filter = new AtomicReference<Predicate<ServerPlayer>>();
                var location = new AtomicReference<>((Position) input[2]);
                var sourceWorld = ((ServerLevel) input[1]).getServerLevel();
                yield mock(LocationalAudioChannel.class, (action, args1) -> switch (action) {
                    case "isClosed" -> false;
                    case "updateLocation" -> { location.set((Position) args1[0]); yield null; }
                    case "setFilter" -> {
                        @SuppressWarnings("unchecked") var value = (Predicate<ServerPlayer>) args1[0];
                        filter.set(value);
                        yield null;
                    }
                    case "send" -> {
                        // Deliberately expose all connected players to the callback.
                        for (var con : connections.values()) {
                            if (filter.get().test(con.getPlayer())) {
                                nearby.add(new SpeakerFrame(con.getPlayer().getUuid(), location.get().getX(), sourceWorld));
                            }
                        }
                        yield null;
                    }
                    default -> null;
                });
            }
            default -> null;
        });
        var packet = mock(MicrophonePacket.class, (method, input) -> null);

        Events events = new Events();
        new PhoneVoicePlugin().registerEvents(events);
        check(!PhoneVoice.ready(a), "Absent SVC does not provide voice");
        events.send(VoicechatServerStartedEvent.class, mock(VoicechatServerStartedEvent.class, (method, input) -> api));

        java.util.function.Function<UUID, Boolean> mic = id -> {
            var cancelled = new AtomicBoolean();
            var event = mock(MicrophonePacketEvent.class, (method, input) -> switch (method) {
                case "getVoicechat" -> api;
                case "getSenderConnection" -> connections.get(id);
                case "getPacket" -> packet;
                case "cancel" -> { cancelled.set(true); yield true; }
                case "isCancelled" -> cancelled.get();
                default -> null;
            });
            events.send(MicrophonePacketEvent.class, event);
            return cancelled.get();
        };

        check(!mic.apply(a), "An idle phone never diverts proximity speech");
        check(!PhoneVoice.begin(a, a), "No self-call");
        check(PhoneVoice.begin(a, b), "Two connected endpoints can start a private call");
        check(!PhoneVoice.begin(a, bystander), "An existing participant cannot be rerouted");
        check(mic.apply(a) && direct.equals(List.of(b)) && nearby.isEmpty(), "Normal voice goes only to the peer");
        check(registeredCategories.equals(List.of(PhoneVoicePlugin.CALL_CATEGORY))
                && directCategories.equals(registeredCategories), "Only private audio uses its own SVC volume category");
        AtomicInteger sourceReads = new AtomicInteger();
        java.util.function.Consumer<String> outputEvent = category ->
            events.send(OpenALSoundEvent.Post.class, mock(OpenALSoundEvent.Post.class, (method, input) -> switch (method) {
                case "getCategory" -> category;
                case "getChannelId" -> UUID.randomUUID();
                case "getSource" -> { sourceReads.incrementAndGet(); yield 0; }
                default -> null;
            }));
        PhoneVoice.setCallVolume(1.0);
        outputEvent.accept(PhoneVoicePlugin.CALL_CATEGORY);
        check(sourceReads.get() == 0, "The default call gain does not modify OpenAL");
        PhoneVoice.setCallVolume(.5);
        outputEvent.accept("another_voice_category");
        check(sourceReads.get() == 0, "Call gain never modifies ordinary SVC categories");
        outputEvent.accept(PhoneVoicePlugin.CALL_CATEGORY);
        check(sourceReads.get() == 1, "Only the received private-call gain invokes the OpenAL path");
        PhoneVoice.setCallVolume(1.0);
        PhoneVoice.setSpeaker(b, true);
        var bFrames = List.of(new SpeakerFrame(bystander, 12, worldIdentity), new SpeakerFrame(onlyB, 12, worldIdentity));
        check(mic.apply(a) && direct.equals(List.of(b, b)) && nearby.containsAll(bFrames) && nearby.size() == 2,
                "Incoming voice plays around the speaker; endpoints, far-away, disconnected and other worlds excluded");
        nearby.clear();
        check(mic.apply(b) && direct.equals(List.of(b, b, a)) && nearby.containsAll(bFrames) && nearby.size() == 2,
                "Outgoing voice is also audible around the same speaker");
        PhoneVoice.setMuted(a, true);
        nearby.clear();
        check(mic.apply(a) && direct.size() == 3 && nearby.isEmpty(), "Mute also suppresses proximity");
        PhoneVoice.setMuted(a, false);
        check(channelIds.size() == 4 && channelIds.stream().distinct().count() == 4,
                "Each private direction and each talker's speaker audio use separate cached channels");
        PhoneVoice.setSpeaker(a, true);
        check(mic.apply(a) && nearby.size() == 3 && nearby.containsAll(bFrames)
                && nearby.contains(new SpeakerFrame(onlyA, 0, worldIdentity)),
                "Overlapping speaker areas choose exactly one nearest source per listener");
        nearby.clear();
        positions.put(bystander, x(6));
        UUID winner = a.compareTo(b) < 0 ? a : b;
        double winnerX = winner.equals(a) ? 0 : 12;
        check(mic.apply(a) && nearby.size() == 3 && nearby.contains(new SpeakerFrame(bystander, winnerX, worldIdentity)),
                "Equal-distance tie plays once");
        nearby.clear();
        check(mic.apply(b) && nearby.size() == 3 && nearby.contains(new SpeakerFrame(bystander, winnerX, worldIdentity)),
                "Equal-distance tie selects the same physical phone for both speaking directions");
        nearby.clear();
        levels.put(b, wrongLevel);
        check(mic.apply(a) && direct.get(direct.size() - 1).equals(b) && nearby.size() == 3
                && nearby.contains(new SpeakerFrame(otherWorld, 12, wrongWorldIdentity))
                && !nearby.contains(new SpeakerFrame(bystander, 12, worldIdentity)),
                "Cross-world private voice stays live; speaker and its eligible listeners follow dimension");
        nearby.clear();
        PhoneVoice.setSpeaker(b, false);
        PhoneVoice.setSpeakerRadius(4);
        check(mic.apply(a) && nearby.isEmpty(), "Configured smaller radius applies without restarting a call");
        positions.put(bystander, x(3));
        check(mic.apply(a) && nearby.equals(List.of(new SpeakerFrame(bystander, 0, worldIdentity))),
                "A non-participant inside the configured radius receives a copy");
        nearby.clear();
        PhoneVoice.setSpeakerRadius(0);
        check(mic.apply(a) && nearby.isEmpty(), "Server can disable external broadcast without disabling private voice");
        PhoneVoice.setSpeaker(a, false);
        PhoneVoice.setSpeakerRadius(8);
        check(mic.apply(a) && nearby.isEmpty(), "Turning off the last speaker stops all bystander output");
        int directCount = direct.size();
        events.send(PlayerDisconnectedEvent.class, mock(PlayerDisconnectedEvent.class, (method, input) -> b));
        check(!PhoneVoice.ready(b), "A disconnect is latched even if a snapshot is stale");
        check(mic.apply(a) && direct.size() == directCount, "Voice link loss must not fall back to proximity");
        PhoneVoice.end(b);
        check(!mic.apply(a), "Explicit game call teardown restores proximity");
        events.send(VoicechatServerStoppedEvent.class, mock(VoicechatServerStoppedEvent.class, (method, input) -> api));
        check(!PhoneVoice.ready(a), "Stopping voice server resets state");
        var directory = java.nio.file.Files.createTempDirectory("smartphone-voice-test");
        try {
            PhoneVoice.configure(directory);
            check(java.nio.file.Files.readString(directory.resolve("smartphone-voice.properties")).contains("speakerRadius=8"),
                    "Server default radius is written to the per-world config");
        } finally {
            java.nio.file.Files.deleteIfExists(directory.resolve("smartphone-voice.properties"));
            java.nio.file.Files.delete(directory);
        }
        System.out.println("SmartPhone voice integration: 27 checks passed");
    }
}
