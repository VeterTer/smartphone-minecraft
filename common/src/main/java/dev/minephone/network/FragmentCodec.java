package dev.minephone.network;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/** Ordered, integrity-checked transfers below Minecraft 1.20.1's 32 KiB C2S limit. */
public final class FragmentCodec {
    public static final int MESSAGE_LIMIT=196_608;
    public static final int BODY_LIMIT=24*1024;
    private static final int HEADER=Long.BYTES+Integer.BYTES*2+1;
    public static final int FRAME_LIMIT=HEADER+BODY_LIMIT;
    private static final long MAX_AGE=2_000_000_000L;
    // 60 independent JPEGs/sec plus chat/photo/control headroom; one in-progress assembly per connection.
    private static final int BUDGET_BYTES=3_600_000, BUDGET_PARTS=200;
    private static final AtomicLong NEXT=new AtomicLong();

    private FragmentCodec(){}

    public static boolean send(byte[] packet,Consumer<byte[]> wire){
        Objects.requireNonNull(wire);
        if(packet==null||packet.length==0||packet.length>MESSAGE_LIMIT)return false;
        long transfer=NEXT.incrementAndGet();
        int checksum=checksum(packet);
        for(int offset=0;offset<packet.length;offset+=BODY_LIMIT){
            int len=Math.min(BODY_LIMIT,packet.length-offset);
            var fragment=ByteBuffer.allocate(HEADER+len);
            fragment.putLong(transfer).putInt(packet.length).putInt(checksum).put((byte)(offset/BODY_LIMIT));
            fragment.put(packet,offset,len);wire.accept(fragment.array());
        }
        return true;
    }

    private static int checksum(byte[] bytes){
        var crc=new CRC32();crc.update(bytes);return(int)crc.getValue();
    }

    public static final class Assembly {
        private byte[] pending;
        private long transfer;
        private int expectedChecksum, next;
        private long started;
        private long budgetAt=Long.MIN_VALUE;
        private int budgetUsed, partsUsed;

        /** Sender identity comes from the native connection; this ID only binds one assembly together. */
        public byte[] accept(byte[] fragment){return acceptAt(fragment,System.nanoTime());}

        byte[] acceptAt(byte[] fragment,long now){
            if(fragment==null||fragment.length<=HEADER||fragment.length>FRAME_LIMIT)return reject();
            if(budgetAt==Long.MIN_VALUE||now-budgetAt>1_000_000_000L){
                budgetAt=now;budgetUsed=0;partsUsed=0;
            }
            if(++partsUsed>BUDGET_PARTS||budgetUsed>BUDGET_BYTES-fragment.length)return reject();
            budgetUsed+=fragment.length;
            var header=ByteBuffer.wrap(fragment);
            long id=header.getLong();
            int length=header.getInt(),crc=header.getInt(),number=header.get()&255;
            if(length<=0||length>MESSAGE_LIMIT||number>=8)return reject();
            int offset=number*BODY_LIMIT;
            if(offset>=length||fragment.length-HEADER!=Math.min(BODY_LIMIT,length-offset))return reject();
            if(number==0){
                if(pending!=null&&transfer==id&&now-started<=MAX_AGE)return reject();
                pending=new byte[length];started=now;next=0;transfer=id;expectedChecksum=crc;
            }else if(pending==null||transfer!=id||expectedChecksum!=crc||pending.length!=length||next!=number||now-started>MAX_AGE){
                return reject();
            }
            System.arraycopy(fragment,HEADER,pending,offset,fragment.length-HEADER);next++;
            if(offset+fragment.length-HEADER<length)return null;
            byte[] complete=expectedChecksum==checksum(pending)?pending:null;
            reset();return complete;
        }

        public void reap(long now){if(pending!=null&&now-started>MAX_AGE)reset();}
        public void reset(){pending=null;next=0;transfer=0;expectedChecksum=0;}
        private byte[] reject(){reset();return null;}
    }
}
