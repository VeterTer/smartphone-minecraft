package dev.minephone.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import net.minecraft.client.Minecraft;

/** Preferences are client-side except for the access policy sent to the server. */
final class PhoneSettings {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    boolean light = true, silent, doNotDisturb, mirror = true, autoPhotos, compatibleCamera;
    boolean allowCalls = true, allowMessages = true, readReceipts = true;
    int wallpaper, photoQuality = 1, videoQuality = 1, ringtone;
    double scale = 1, offsetX, offsetY, animation = 1, brightness = 1;
    double ringVolume = .52, callVolume = 1;
    private static PhoneSettings data;
    private static Path file() { return Minecraft.getInstance().gameDirectory.toPath().resolve("smartphone/settings.json"); }
    static PhoneSettings get() {
        if (data != null) return data;
        try {
            Path path = file();
            if (Files.size(path) <= 8192) data = JSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), PhoneSettings.class);
        } catch (IOException | RuntimeException ignored) {}
        if (data == null) data = new PhoneSettings();
        data.clamp();
        return data;
    }
    static void save() {
        var prefs = get(); prefs.clamp();
        Path path = file(), temp = path.resolveSibling("settings.tmp");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(temp, JSON.toJson(prefs), StandardCharsets.UTF_8);
            try { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException ex) { PhoneClient.notice(PhoneClient.tr("Не удалось сохранить настройки", "Could not save settings")); }
    }
    private void clamp() {
        wallpaper = Math.max(0, Math.min(PhoneWallpaper.CUSTOM, wallpaper));
        photoQuality = Math.max(0, Math.min(2, photoQuality));
        videoQuality = Math.max(0, Math.min(2, videoQuality));
        ringtone = Math.floorMod(ringtone, 3);
        scale = limit(scale,.75,1.2,1); offsetX=limit(offsetX,-.15,.15,0);offsetY=limit(offsetY,-.10,.10,0);
        animation=limit(animation,0,1,1);brightness=limit(brightness,.35,1.2,1);
        ringVolume=limit(ringVolume,0,1,.52); callVolume=limit(callVolume,0,1,1);
    }
    private static double limit(double v,double min,double max,double fallback) {
        return Double.isFinite(v) ? Math.max(min,Math.min(max,v)) : fallback;
    }
}
