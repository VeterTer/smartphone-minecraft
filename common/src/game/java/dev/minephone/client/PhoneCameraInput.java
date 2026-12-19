package dev.minephone.client;

import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/** Gives the live viewfinder normal Minecraft mouse look without closing the phone Screen. */
public final class PhoneCameraInput {
    private static PhoneScreen owner;
    private static boolean grabbing;

    private PhoneCameraInput() {}

    static void update(PhoneScreen screen) {
        Minecraft client=Minecraft.getInstance();
        if(client.screen!=screen || !screen.liveCameraPage() || client.getOverlay()!=null
                || client.player==null || client.level==null || !client.isWindowActive()) {
            release(screen);
            return;
        }
        if(owner==screen&&client.mouseHandler.isMouseGrabbed())return;
        owner=screen;
        grabbing=true;
        try {
            client.mouseHandler.grabMouse();
        } finally {
            grabbing=false;
            if(!client.mouseHandler.isMouseGrabbed())owner=null;
        }
    }

    static void release(PhoneScreen screen) {
        if(owner!=screen)return;
        owner=null;
        Minecraft.getInstance().mouseHandler.releaseMouse();
    }

    public static boolean preservingScreen() {
        return grabbing && owner!=null && Minecraft.getInstance().screen==owner;
    }

    public static void suspend() {
        if(owner!=null)release(owner);
    }

    private static PhoneScreen live(long window) {
        Minecraft client=Minecraft.getInstance();
        if(window!=client.getWindow().getWindow() || owner==null)return null;
        if(client.screen!=owner || !owner.liveCameraPage() || client.getOverlay()!=null || !client.isWindowActive()) {
            suspend();
            return null;
        }
        return owner;
    }

    public static boolean mouseButton(long window,int button,int action) {
        if(live(window)==null)return false;
        if(action==GLFW.GLFW_PRESS) {
            switch(button) {
                case GLFW.GLFW_MOUSE_BUTTON_LEFT -> PhoneClient.takePhoto();
                case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> PhoneClient.flipCamera();
                default -> {}
            }
        }
        return true;
    }

    public static boolean scroll(long window,double vertical) {
        if(live(window)==null)return false;
        if(Double.isFinite(vertical)&&vertical!=0)
            PhoneMedia.setZoom(PhoneMedia.zoom()+.25*Math.signum(vertical));
        return true;
    }
}
