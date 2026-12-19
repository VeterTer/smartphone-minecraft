package dev.minephone.voice;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Loaded only in the local SVC audio callback; the dedicated server never touches LWJGL. */
final class PhoneCallGain {
    private static final int AL_GAIN = 0x100A;
    private static final MethodHandle GET_GAIN;
    private static final MethodHandle SET_GAIN;

    static {
        MethodHandle get = null;
        MethodHandle set = null;
        try {
            // Minecraft supplies LWJGL OpenAL on clients; the optional audio integration does
            // not require it as a standalone client-module or server classpath dependency.
            Class<?> al = Class.forName("org.lwjgl.openal.AL10");
            var lookup = MethodHandles.publicLookup();
            get = lookup.findStatic(al, "alGetSourcef", MethodType.methodType(float.class, int.class, int.class));
            set = lookup.findStatic(al, "alSourcef", MethodType.methodType(void.class, int.class, int.class, float.class));
        } catch (ReflectiveOperationException | LinkageError ex) {
            System.getLogger(PhoneCallGain.class.getName()).log(System.Logger.Level.WARNING,
                    "SmartPhone volume adjustment needs the client OpenAL binding.");
        }
        GET_GAIN = get;
        SET_GAIN = set;
    }

    private PhoneCallGain() {}

    static void apply(int source, float multiplier) {
        if (GET_GAIN == null || SET_GAIN == null) return;
        // SVC sets a fresh base gain before every Post callback, including user and master gain.
        // Multiplying that gain once leaves all other SVC channels untouched.
        try {
            float previous = (float) GET_GAIN.invokeExact(source, AL_GAIN);
            SET_GAIN.invokeExact(source, AL_GAIN, previous * multiplier);
        } catch (RuntimeException | LinkageError unavailable) {
            // A client teardown or disconnected audio device must not interrupt other SVC audio.
        } catch (Error fatal) {
            throw fatal;
        } catch (Throwable impossibleChecked) {
            throw new AssertionError(impossibleChecked);
        }
    }
}
