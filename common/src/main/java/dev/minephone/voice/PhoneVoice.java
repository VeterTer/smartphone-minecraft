package dev.minephone.voice;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Main-thread call control shared by all loaders; no class loading dependency on Simple Voice Chat. */
public final class PhoneVoice {
    @FunctionalInterface
    interface Availability {
        boolean connected(UUID player);
    }

    record Delivery(UUID sender, UUID receiver, UUID privateChannel, boolean senderSpeaker,
                    boolean receiverSpeaker, float speakerRadius) {}

    private static final float DEFAULT_RADIUS = 8F;
    private static final System.Logger LOGGER = System.getLogger(PhoneVoice.class.getName());

    private static final class Side {
        final UUID peer;
        final UUID privateChannel = UUID.randomUUID();
        boolean muted;
        boolean speaker;
        boolean lost;

        Side(UUID peer) {
            this.peer = peer;
        }
    }

    private static final Map<UUID, Side> CALLS = new HashMap<>();
    private static Availability availability;
    private static Consumer<UUID> onEnded;
    private static float speakerRadius = DEFAULT_RADIUS;
    private static volatile float callVolume = 1F;

    private PhoneVoice() {}

    public static synchronized boolean ready(UUID player) {
        if (player == null || availability == null) return false;
        Side side = CALLS.get(player);
        if (side != null && side.lost) return false;
        try {
            return availability.connected(player);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Call only after the game server accepted the invitation on both participants' behalf. */
    public static synchronized boolean begin(UUID a, UUID b) {
        if (a == null || b == null || a.equals(b) || CALLS.containsKey(a) || CALLS.containsKey(b)
                || !ready(a) || !ready(b)) return false;
        CALLS.put(a, new Side(b));
        CALLS.put(b, new Side(a));
        return true;
    }

    public static synchronized void end(UUID who) {
        Side side = CALLS.remove(who);
        if (side == null) return;
        CALLS.remove(side.peer);
        if (onEnded != null) {
            onEnded.accept(who);
            onEnded.accept(side.peer);
        }
    }

    public static synchronized void setMuted(UUID who, boolean muted) {
        Side side = CALLS.get(who);
        if (side != null) side.muted = muted;
    }

    /** Each accepted call participant has an independent speaker-phone switch. */
    public static synchronized void setSpeaker(UUID holder, boolean enabled) {
        Side side = CALLS.get(holder);
        if (side != null) side.speaker = enabled;
    }

    public static synchronized void setSpeakerRadius(float blocks) {
        speakerRadius = Float.isFinite(blocks) ? Math.max(0F, Math.min(64F, blocks)) : DEFAULT_RADIUS;
    }

    /** Local received private-call volume. There is no gameplay or server packet involved. */
    public static void setCallVolume(double amount) {
        callVolume = Double.isFinite(amount) ? (float) Math.max(0, Math.min(1, amount)) : 1F;
    }

    static float callVolume() {
        return callVolume;
    }

    /** Read per-world configuration at game server startup. A zero radius disables broadcast. */
    public static void configure(Path worldDirectory) {
        var file = worldDirectory.resolve("smartphone-voice.properties");
        float radius = DEFAULT_RADIUS;
        var config = new Properties();
        try {
            if (Files.notExists(file)) {
                try (var writer = Files.newBufferedWriter(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    writer.write("# Radius in blocks (0 disables loudspeaker; maximum 64)\nspeakerRadius=8\n");
                }
            } else {
                try (var reader = Files.newBufferedReader(file)) {
                    config.load(reader);
                }
                radius = Float.parseFloat(config.getProperty("speakerRadius", "8").trim());
                if (!Float.isFinite(radius)) throw new NumberFormatException();
            }
        } catch (IOException | IllegalArgumentException ex) {
            LOGGER.log(System.Logger.Level.WARNING, "Cannot load SmartPhone speaker radius; using 8 blocks.");
            radius = DEFAULT_RADIUS;
        }
        setSpeakerRadius(radius);
    }

    static synchronized void install(Availability current, Consumer<UUID> cleanup) {
        shutdown();
        availability = Objects.requireNonNull(current);
        onEnded = Objects.requireNonNull(cleanup);
    }

    static synchronized void shutdown() {
        availability = null;
        if (onEnded != null) CALLS.keySet().forEach(onEnded);
        CALLS.clear();
        onEnded = null;
    }

    static synchronized void connectionLost(UUID who) {
        Side side = CALLS.get(who);
        if (side != null) {
            side.lost = true;
            // Keep the pair in the map (muted and intercepted) until game-level teardown.
            // Dropping the route now could emit proximity audio while the call UI still says private.
            side.speaker = false;
            Side peer = CALLS.get(side.peer);
            if (peer != null) peer.speaker = false;
        }
    }

    /** The cancellation and delivery decision is atomic with mute, hang-up and speaker consent. */
    static synchronized boolean route(UUID sender, BooleanSupplier cancel, Consumer<Delivery> output) {
        Side from = CALLS.get(sender);
        if (from == null) return false;
        if (!cancel.getAsBoolean()) return true;
        Side to = CALLS.get(from.peer);
        if (from.muted || to == null || !ready(sender) || !ready(from.peer)) return true;
        output.accept(new Delivery(sender, from.peer, from.privateChannel, from.speaker, to.speaker, speakerRadius));
        return true;
    }
}
