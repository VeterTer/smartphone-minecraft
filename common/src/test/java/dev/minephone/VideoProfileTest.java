package dev.minephone;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoProfileTest {
    @Test void capturesAtSixtyWithoutFallingToThirtyOnRoundedClock() {
        int count=0;long next=0;
        for(int i=0;i<60;i++){
            long now=1+i*1_000_000_000L/60+(i%3==1?-150_000:0);
            if(VideoProfile.due(next,now)){
                count++;next=VideoProfile.ULTRA.next(next,now);
            }
        }
        assertEquals(60,count);
        assertFalse(VideoProfile.due(next,999_000_000L));
    }

    @Test void lateCaptureDoesNotQueueACatchupBurst() {
        long next = VideoProfile.BALANCED.next(50_000_000L,390_000_000L);
        assertTrue(next>422_000_000L);
        assertFalse(VideoProfile.due(next,390_000_001L));
    }

    @Test void portraitProfilesAndFallbackOrder() {
        for(var mode:VideoProfile.values()){
            assertEquals(mode.width*16,mode.height*9);
            assertTrue(mode.width<=VideoProfile.MAX_WIDTH&&mode.height<=VideoProfile.MAX_HEIGHT);
        }
        assertEquals(VideoProfile.HD,VideoProfile.ULTRA.lower());
        assertEquals(30,VideoProfile.HD.fps);
        assertEquals(30,VideoProfile.preferred(1).fps);
        assertEquals(30,VideoProfile.SAVER.lower().fps);
    }

    @Test void twoRateLimitsApplySeparatelyAndClockRollbackGainsNoBudget(){
        var quota = new VideoQuota(60,2_880_000,8,96_000);
        assertTrue(quota.tryFrame(48_000,1000));assertTrue(quota.tryFrame(48_000,1000));
        assertFalse(quota.tryFrame(48_000,1000));
        assertFalse(quota.tryFrame(48_000,500));
        assertFalse(quota.tryFrame(48_000,1016));
        assertTrue(quota.tryFrame(48_000,1017));
    }
}
