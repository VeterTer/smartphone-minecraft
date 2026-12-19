package dev.minephone.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** An explicitly chosen picture is resized locally; neither the path nor the picture enters the networking layer. */
final class PhoneWallpaper {
    static final int BUILT_INS = 4;
    static final int CUSTOM = BUILT_INS;
    private static final int WIDTH = 640, HEIGHT = 952;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SIDE = 12_000;
    private static final long MAX_PIXELS = 32_000_000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "SmartPhone wallpaper");
        thread.setDaemon(true);
        return thread;
    });
    private static boolean started, busy;
    private static ResourceLocation texture;

    private PhoneWallpaper() {}

    private static Minecraft client() { return Minecraft.getInstance(); }
    private static Path file() { return client().gameDirectory.toPath().resolve("smartphone/wallpaper.jpg"); }
    static boolean busy() { return busy; }

    static int count() {
        load();
        return BUILT_INS + (texture == null ? 0 : 1);
    }

    static boolean draw(GuiGraphics g, int x, int y, int w, int h) {
        load();
        if (texture == null) return false;
        g.blit(texture, x, y, w, h, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT);
        return true;
    }

    private static void load() {
        if (started) return;
        started = true;
        Path destination = file();
        IO.execute(() -> {
            try {
                byte[] bytes = read(destination);
                // Re-validate the local file too; it may have been manually replaced.
                NativeImage decoded = NativeImage.read(new ByteArrayInputStream(resize(bytes)));
                client().execute(() -> upload(decoded));
            } catch (IOException | RuntimeException ignored) {
                // Missing/unusable custom wallpaper falls back to the built-in art.
            }
        });
    }

    static boolean hasDesktopPicker() {
        return org.lwjgl.system.Platform.get() == org.lwjgl.system.Platform.WINDOWS;
    }

    static void chooseFile() {
        // Minecraft deliberately launches with AWT headless. Use its bundled LWJGL picker on
        // Windows; the in-game path and drop controls also work without a native desktop picker.
        if (!hasDesktopPicker() || !begin()) return;
        String title = PhoneClient.tr("Выбрать обои (PNG/JPEG)", "Choose wallpaper (PNG/JPEG)");
        IO.execute(() -> {
            String selected;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var extensions = stack.mallocPointer(3);
                extensions.put(stack.UTF8("*.png")).put(stack.UTF8("*.jpg")).put(stack.UTF8("*.jpeg")).flip();
                selected = TinyFileDialogs.tinyfd_openFileDialog(title, "", extensions, "PNG/JPEG", false);
            } catch (RuntimeException | LinkageError ex) {
                client().execute(() -> {
                    busy = false;
                    PhoneClient.notice(PhoneClient.tr("Вставь путь или перетащи фото в окно", "Paste a path or drop a photo into the window"));
                });
                return;
            }
            client().execute(() -> {
                busy = false;
                if (selected != null) selectPath(selected);
            });
        });
    }

    static void selectPath(String value) {
        try {
            var path = value.strip();
            if (path.length() >= 2 && path.startsWith("\"") && path.endsWith("\""))
                path = path.substring(1, path.length()-1);
            if (path.isEmpty()) throw new IllegalArgumentException("Empty path");
            selectPath(Path.of(path));
        } catch (IllegalArgumentException ex) {
            PhoneClient.notice(PhoneClient.tr("Вставь полный путь к фото", "Paste the full path to the photo"));
        }
    }

    static void selectPath(Path path) {
        if (!path.isAbsolute()) {
            PhoneClient.notice(PhoneClient.tr("Вставь полный путь к фото", "Paste the full path to the photo"));
            return;
        }
        if (begin()) importFile(path);
    }

    private static boolean hasExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpeg") || lower.endsWith(".jpg");
    }

    private static void importFile(Path path) {
        importPicture(() -> {
            if (path.getFileName() == null || !hasExtension(path.getFileName().toString()))
                throw new IOException("Unexpected extension");
            return read(path);
        });
    }

    static boolean importGallery(String base64) {
        if (base64.isBlank() || !begin()) return false;
        importPicture(() -> {
            if (base64.length() > 4 * ((MAX_BYTES + 2) / 3)) throw new IOException("Image too large");
            return Base64.getDecoder().decode(base64);
        });
        return true;
    }

    private static boolean begin() {
        if (busy) return false;
        load();
        busy = true;
        return true;
    }

    @FunctionalInterface
    private interface Source { byte[] read() throws IOException; }

    private static void importPicture(Source source) {
        Path destination = file();
        IO.execute(() -> {
            try {
                byte[] clean = resize(source.read());
                save(destination, clean);
                NativeImage decoded = NativeImage.read(new ByteArrayInputStream(clean));
                client().execute(() -> {
                    busy = false;
                    if (upload(decoded)) {
                        PhoneSettings.get().wallpaper = CUSTOM;
                        PhoneSettings.save();
                        PhoneClient.notice(PhoneClient.tr("Обои установлены", "Wallpaper set"));
                    } else failed();
                });
            } catch (IOException | RuntimeException ex) {
                client().execute(() -> { busy = false; failed(); });
            }
        });
    }

    private static void failed() {
        PhoneClient.notice(PhoneClient.tr("Нужен PNG или JPEG до 16 МБ и 32 Мп", "Use a PNG or JPEG up to 16 MB and 32 MP"));
    }

    private static byte[] read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_BYTES)
            throw new IOException("Not a regular image file or too large");
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = in.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) throw new IOException("Image too large");
            return data;
        }
    }

    static byte[] resize(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("Invalid image size");
        BufferedImage picture;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Not an image");
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("jpeg") && !format.equalsIgnoreCase("png"))
                    throw new IOException("Only PNG and JPEG are accepted");
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || w > MAX_SIDE || h > MAX_SIDE || (long)w * h > MAX_PIXELS)
                    throw new IOException("Invalid image dimensions");
                var params = reader.getDefaultReadParam();
                int step = Math.max(1, Math.min(w / WIDTH, h / HEIGHT));
                params.setSourceSubsampling(step, step, 0, 0);
                picture = reader.read(0, params);
            } finally { reader.dispose(); }
        }
        try {
            var viewport = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            var g = viewport.createGraphics();
            try {
                g.setColor(new Color(0x171b23));
                g.fillRect(0, 0, WIDTH, HEIGHT);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                double scale = Math.max(WIDTH / (double)picture.getWidth(), HEIGHT / (double)picture.getHeight());
                int w = (int)Math.ceil(picture.getWidth() * scale), h = (int)Math.ceil(picture.getHeight() * scale);
                g.drawImage(picture, (WIDTH-w)/2, (HEIGHT-h)/2, w, h, null);
            } finally { g.dispose(); }
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(viewport, "jpeg", output)) throw new IOException("Missing JPEG encoder");
            return output.toByteArray();
        } finally { picture.flush(); }
    }

    private static void save(Path path, byte[] clean) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "wallpaper-", ".tmp");
        try {
            Files.write(temp, clean);
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }

    private static boolean upload(NativeImage decoded) {
        var manager = client().getTextureManager();
        DynamicTexture created = null;
        try {
            created = new DynamicTexture(decoded);
            ResourceLocation id = manager.register("smartphone_wallpaper", created);
            if (texture != null) manager.release(texture);
            texture = id;
            return true;
        } catch (RuntimeException ex) {
            if (created == null) decoded.close();
            else created.close();
            return false;
        }
    }
}
