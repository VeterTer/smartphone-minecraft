package dev.minephone.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minephone.CallWalk;
import dev.minephone.mixin.PhoneMovementKeyAccess;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.util.BitSet;

/** Polls the local keyboard only for movement; never changes global KeyMapping state. */
public final class PhoneCallMovement {
    private static final BitSet SCANCODES = new BitSet(4096);
    private PhoneCallMovement() {}

    /** GLFW sends releases, including synthetic releases when the focused window loses focus. */
    public static void keyboardEvent(int scancode, int action) {
        if (scancode <= 0 || scancode >= 4096) return;
        if (action == GLFW.GLFW_RELEASE) SCANCODES.clear(scancode);
        else if (action == GLFW.GLFW_PRESS || action == GLFW.GLFW_REPEAT) SCANCODES.set(scancode);
    }

    public static CallWalk sample() {
        var mc = Minecraft.getInstance();
        if (!mc.isWindowActive()) {
            SCANCODES.clear();
            return null;
        }
        if (mc.player == null || mc.level == null || mc.isPaused()
                || !(mc.screen instanceof PhoneScreen phone) || !phone.allowsWorldMovement()) {
            return null;
        }
        long window = mc.getWindow().getWindow();
        var controls = mc.options;
        return new CallWalk(down(window, controls.keyUp), down(window, controls.keyDown),
                down(window, controls.keyLeft), down(window, controls.keyRight),
                down(window, controls.keyJump), down(window, controls.keyShift));
    }

    private static boolean down(long window, KeyMapping binding) {
        var key = ((PhoneMovementKeyAccess) (Object) binding).smartphone$movementKey();
        int value = key.getValue();
        if (key.getType() == InputConstants.Type.KEYSYM) {
            return value >= GLFW.GLFW_KEY_SPACE && value <= GLFW.GLFW_KEY_LAST
                    && InputConstants.isKeyDown(window, value);
        }
        if (key.getType() == InputConstants.Type.SCANCODE) {
            return value > 0 && value < 4096 && SCANCODES.get(value);
        }
        // Keep mouse buttons exclusive to the on-screen controls instead of walking on a tap.
        return false;
    }
}
