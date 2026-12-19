package dev.minephone;

/** Small per-sender and world-wide video budgets. Allows batched TCP arrivals on a 20 TPS server. */
final class VideoQuota {
    private final double framesPerMillis, bytesPerMillis;
    private final int burstFrames, burstBytes;
    private boolean started;
    private long checkedAt;
    private double frames, bytes;

    VideoQuota(int framesPerSecond, int bytesPerSecond, int burstFrames, int burstBytes) {
        this.framesPerMillis = framesPerSecond / 1000d;
        this.bytesPerMillis = bytesPerSecond / 1000d;
        this.burstFrames = burstFrames;
        this.burstBytes = burstBytes;
        frames = burstFrames;
        bytes = burstBytes;
    }

    boolean tryFrame(int size, long now) {
        if (started && now > checkedAt) {
            long elapsed = Math.min(now - checkedAt, 1000L);
            frames = Math.min(burstFrames, frames + elapsed * framesPerMillis);
            bytes = Math.min(burstBytes, bytes + elapsed * bytesPerMillis);
        }
        if (!started || now > checkedAt) checkedAt = now;
        started = true;
        if (size <= 0 || frames + 1e-8 < 1d || bytes + 1e-8 < size) return false;
        frames -= 1d;
        bytes -= size;
        return true;
    }
}
