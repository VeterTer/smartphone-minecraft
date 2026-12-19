package dev.minephone.voice;

import org.junit.jupiter.api.Test;

class PhoneVoiceTest {
    @Test void routesMicrophoneAndBystandersThroughTheInstalledPlugin() throws Exception {
        PhoneVoiceCheck.main(new String[0]);
    }
}
