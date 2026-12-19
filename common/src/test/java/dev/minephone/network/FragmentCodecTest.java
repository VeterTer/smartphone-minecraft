package dev.minephone.network;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class FragmentCodecTest {
    static List<byte[]> split(byte[] data) {
        var parts = new ArrayList<byte[]>();
        assertTrue(FragmentCodec.send(data,parts::add));
        return parts;
    }

    @Test void largestPhotoFitsNativeWireAndReassemblesExactly() {
        var original = new byte[196608];
        new Random(12).nextBytes(original);
        var parts = split(original);
        assertEquals(8,parts.size());
        var receiver = new FragmentCodec.Assembly();
        for (int i = 0; i < 7; i++) {
            assertTrue(parts.get(i).length < 32767);
            assertNull(receiver.acceptAt(parts.get(i),i));
        }
        assertArrayEquals(original,receiver.acceptAt(parts.get(7),7));
    }

    @Test void sixtyLargeFramesFitOneSecondAndLeaveRoomForControl() {
        var receiver = new FragmentCodec.Assembly();
        byte[] payload = new byte[48_128];
        new Random(7).nextBytes(payload);
        for (int i=0;i<60;i++) {
            var parts=split(payload);
            long now=i*1_000_000_000L/60;
            assertEquals(2,parts.size());
            assertNull(receiver.acceptAt(parts.get(0),now));
            assertArrayEquals(payload,receiver.acceptAt(parts.get(1),now));
        }
        assertArrayEquals(new byte[]{1,2},receiver.acceptAt(split(new byte[]{1,2}).get(0),999_000_000L));
    }

    @Test void excessiveTinyFragmentsAreBoundedWithinASecond() {
        var receiver = new FragmentCodec.Assembly();
        var frame=split(new byte[]{2,3}).get(0);
        for(int i=0;i<200;i++)assertNotNull(receiver.acceptAt(frame,i));
        assertNull(receiver.acceptAt(frame,999_000_000L));
        assertNotNull(receiver.acceptAt(frame,1_000_000_001L));
    }

    @Test void smallMessageDoesNotWaitForAnotherFragment() {
        byte[] original = {3,1,4,1};
        assertArrayEquals(original,new FragmentCodec.Assembly().accept(split(original).get(0)));
    }

    @Test void cannotMixClientsOrSendBadParts() {
        var parts = split(new byte[50000]);
        var a = new FragmentCodec.Assembly();
        var b = new FragmentCodec.Assembly();
        assertNull(a.acceptAt(parts.get(0),1));
        assertNull(b.acceptAt(parts.get(1),2));
        assertNull(a.acceptAt(parts.get(2),3));
        assertNull(a.acceptAt(parts.get(1),4));
        assertNull(a.acceptAt(new byte[] {1,0,0,0,0,2},5));
        assertFalse(FragmentCodec.send(new byte[196609],ignored -> fail()));
    }

    @Test void expiredOrDuplicateFragmentsCannotCompleteAReassembly() {
        var parts = split(new byte[25000]);
        var rx = new FragmentCodec.Assembly();
        assertNull(rx.acceptAt(parts.get(0),0));
        rx.reap(2_500_000_000L);
        assertNull(rx.acceptAt(parts.get(1),2_500_000_001L));
        assertNull(rx.acceptAt(parts.get(0),2_500_000_002L));
        assertNotNull(rx.acceptAt(parts.get(1),2_500_000_003L));
        assertNull(rx.acceptAt(parts.get(1),2_500_000_004L));
    }
    @Test void rejectsMixingTransferIdsAndChecksumFailure() {
        byte[] bytes = new byte[25000];
        var first = split(bytes);
        var second = split(bytes);
        var rx = new FragmentCodec.Assembly();
        assertNull(rx.acceptAt(first.get(0),1));
        assertNull(rx.acceptAt(second.get(1),2));
        assertNull(rx.acceptAt(first.get(0),3));
        var tampered = first.get(1).clone();
        tampered[tampered.length-1] ^= 1;
        assertNull(rx.acceptAt(tampered,4));
        assertNull(rx.acceptAt(first.get(0),5));
        assertArrayEquals(bytes,rx.acceptAt(first.get(1),6));
    }
}
