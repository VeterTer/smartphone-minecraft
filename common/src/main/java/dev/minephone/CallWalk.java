package dev.minephone;

/** Direction state for a video-call screen. Vanilla still applies movement physics and speed. */
public record CallWalk(boolean up, boolean down, boolean left, boolean right, boolean jump, boolean sneak) {
    public float forward(float multiplier) { return axis(up, down) * multiplier; }
    public float strafe(float multiplier) { return axis(left, right) * multiplier; }

    private static int axis(boolean positive, boolean negative) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }
}
