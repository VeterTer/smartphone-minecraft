package dev.minephone;

/** Portrait camera targets. Frame pacing uses a nanosecond clock and never queues a catch-up burst. */
public enum VideoProfile {
    FALLBACK(234, 416, 30),
    SAVER(360, 640, 30),
    BALANCED(540, 960, 30),
    HD(720, 1280, 30),
    ULTRA(720, 1280, 60);

    public static final int MAX_WIDTH = 720;
    public static final int MAX_HEIGHT = 1280;
    public static final int MAX_FPS = 60;
    public static final int MAX_JPEG = 36_000;
    public static final int WIRE_BYTES_PER_SECOND = 2_880_000;
    private static final VideoProfile[] PROFILES = values();
    private static final long EARLY_TOLERANCE = 900_000L;

    public final int width, height, fps;
    VideoProfile(int width, int height, int fps) {
        this.width = width;
        this.height = height;
        this.fps = fps;
    }

    public static VideoProfile preferred(int setting) {
        return switch (setting) {
            case 0 -> SAVER;
            case 2 -> ULTRA;
            default -> BALANCED;
        };
    }

    public VideoProfile lower() { return PROFILES[Math.max(0, ordinal() - 1)]; }
    public VideoProfile higher() { return PROFILES[Math.min(PROFILES.length - 1, ordinal() + 1)]; }
    public long period() { return 1_000_000_000L / fps; }

    public static boolean due(long deadline, long now) {
        return deadline == 0L || now - deadline >= -EARLY_TOLERANCE;
    }

    public long next(long previous, long now) {
        long period = period();
        if (previous == 0L || now - previous >= period) return now + period;
        return previous + period;
    }
}
