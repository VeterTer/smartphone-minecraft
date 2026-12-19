package dev.minephone;

/** Eye-facing pitch/yaw in camera space (+Y up, camera looking down -Z). */
public final class HandsetFacing {
    private HandsetFacing() {}
    public record Angles(float yaw,float pitch) {}

    /** Apply yaw, pitch, then a local Z roll; the handset's front normal stays aimed at the eye. */
    public static Angles towardsEye(float x,float y,float z) {
        return new Angles((float)Math.atan2(-x,-z),(float)Math.atan2(y,Math.hypot(x,z)));
    }
}
