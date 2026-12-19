package dev.minephone;

import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PhoneHubTest {
    final UUID a=UUID.randomUUID(),b=UUID.randomUUID(),stranger=UUID.randomUUID();
    final AtomicLong now=new AtomicLong(10_000);
    final Host host=new Host();
    final PhoneHub server=new PhoneHub(host,now::get);

    @Test void privateMessagesAndPhotosDoNotReachAnUnrelatedClient()throws Exception{
        join();
        var text=request("text",b);text.addProperty("text","Hi ");text.addProperty("from",stranger.toString());
        send(a,text);
        assertEquals(a.toString(),host.last(b,"message").get("from").getAsString());
        assertEquals("Hi",host.last(b,"message").get("text").getAsString());
        assertNull(host.last(stranger,"message"));
        now.addAndGet(500);
        var photo=request("photo",b);photo.addProperty("data",jpeg(320,180));send(a,photo);
        assertEquals("photo",host.last(b,"message").get("kind").getAsString());
        send(b,request("history",a));assertEquals(2,host.last(b,"history").getAsJsonArray("messages").size());
        send(stranger,request("history",a));assertEquals(0,host.last(stranger,"history").getAsJsonArray("messages").size());
    }

    @Test void callNeedsRecipientConsentAndServerVoiceThenCleansUpOnDisconnect()throws Exception{
        join();
        var invite=request("call",b);invite.addProperty("video",true);send(a,invite);
        UUID id=PhoneWire.uuid(host.last(b,"call"),"id");
        assertNotNull(id);assertEquals("ringing",PhoneWire.text(host.last(b,"call"),"mode"));
        assertFalse(host.active);
        send(a,control("accept",id,false));send(stranger,control("accept",id,false));assertFalse(host.active);
        send(b,control("accept",id,false));assertTrue(host.active);
        assertEquals("active",PhoneWire.text(host.last(a,"call"),"mode"));
        var frame=control("frame",id,false);frame.addProperty("data",jpeg(192,108));
        send(a,frame);assertNull(host.last(b,"frame"));
        send(a,control("camera",id,true));send(a,frame);
        assertNotNull(host.last(b,"frame"));assertNull(host.last(stranger,"frame"));
        send(b,control("speaker",id,true));assertEquals(b,host.speaker);
        assertTrue(PhoneWire.flag(host.last(a,"call"),"remoteSpeaker"));
        send(a,control("mute",id,true));assertEquals(a,host.mute);
        server.leave(b);assertFalse(host.active);
        assertEquals("ended",PhoneWire.text(host.last(a,"call"),"mode"));
    }

    @Test void sixtyHdFramesInServerTickBatchesDoNotStarveCallControls() throws Exception {
        join();
        var invite=request("call",b);invite.addProperty("video",true);send(a,invite);
        UUID id=PhoneWire.uuid(host.last(b,"call"),"id");
        send(b,control("accept",id,false));send(a,control("camera",id,true));
        var frame=control("frame",id,false);frame.addProperty("data",jpeg(720,1280));
        byte[] wire=PhoneWire.encode(frame);
        for(int tick=0;tick<20;tick++){
            now.addAndGet(50);
            for(int count=0;count<3;count++)server.receive(a,wire);
        }
        // Unrelated viewers and retired or disabled calls must not get camera data.
        assertEquals(60,host.count(b,"frame"));
        assertEquals(0,host.count(stranger,"frame"));
        send(a,control("mute",id,true));assertEquals(a,host.mute);
        send(a,control("camera",id,false));server.receive(a,wire);
        assertEquals(60,host.count(b,"frame"));
        send(a,control("end",id,false));server.receive(a,wire);
        assertEquals(60,host.count(b,"frame"));
    }

    @Test void legitimateRatePassesButConcurrentBurstIsBounded() throws Exception {
        join();
        var invite=request("call",b);invite.addProperty("video",true);send(a,invite);
        UUID id=PhoneWire.uuid(host.last(b,"call"),"id");send(b,control("accept",id,false));send(a,control("camera",id,true));
        var frame=control("frame",id,false);frame.addProperty("data",jpeg(720,1280));
        byte[] wire=PhoneWire.encode(frame);
        for(int i=0;i<50;i++)server.receive(a,wire);
        assertEquals(8,host.count(b,"frame"));
        now.addAndGet(50);
        for(int i=0;i<4;i++)server.receive(a,wire);
        assertEquals(11,host.count(b,"frame"));
    }

    @Test void wrongIdAndUnreadyVoiceDoNotActivateAndRingingExpires(){
        join();host.ready=false;
        send(a,request("call",b));assertNotNull(host.last(a,"error"));assertNull(host.last(b,"call"));
        host.ready=true;now.addAndGet(2100);send(a,request("call",b));
        send(b,control("accept",UUID.randomUUID(),true));assertFalse(host.active);
        now.addAndGet(30_001);server.tick();
        assertEquals("ended",PhoneWire.text(host.last(b,"call"),"mode"));
    }

    @Test void mediaValidationCapsDimensionsAndRejectsTruncatedOrNonJpeg()throws Exception{
        assertTrue(PhoneWire.jpeg(jpeg(384,216),false));assertTrue(PhoneWire.jpeg(jpeg(720,1280),true));
        assertFalse(PhoneWire.jpeg(jpeg(1281,216),false));assertFalse(PhoneWire.jpeg(jpeg(721,1280),true));
        assertFalse(PhoneWire.jpeg(jpeg(720,1281),true));
        assertFalse(PhoneWire.jpeg(jpeg(200,100).substring(0,180),true));
        assertFalse(PhoneWire.jpeg("anything else",true));
        assertNull(PhoneWire.decode(new byte[PhoneWire.MAX_PACKET+1]));
        assertNull(PhoneWire.decode(("{\"x\":"+"[".repeat(12)+"0"+"]".repeat(12)+"}").getBytes()));
    }

    @Test void dropOfVoiceLinkSuppressesCallStateAndPoseIsOwnedBySender(){
        join();
        var pose=control("pose",UUID.randomUUID(),false);pose.addProperty("open",true);pose.addProperty("player",stranger.toString());send(a,pose);
        assertEquals(a,PhoneWire.uuid(host.last(b,"pose"),"player"));
        send(a,request("call",b));var id=PhoneWire.uuid(host.last(b,"call"),"id");send(b,control("accept",id,true));
        assertTrue(host.active);
        host.ready=false;server.tick();assertFalse(host.active);assertEquals("ended",PhoneWire.text(host.last(a,"call"),"mode"));
    }

    void join(){send(a,PhoneWire.packet("hello"));send(b,PhoneWire.packet("hello"));send(stranger,PhoneWire.packet("hello"));}
    void send(UUID actor,JsonObject packet){server.receive(actor,PhoneWire.encode(packet));}
    static JsonObject request(String op,UUID peer){var q=PhoneWire.packet(op);q.addProperty("peer",peer.toString());return q;}
    static JsonObject control(String op,UUID id,boolean enabled){var q=PhoneWire.packet(op);q.addProperty("id",id.toString());q.addProperty("enabled",enabled);return q;}
    static String jpeg(int width,int height)throws Exception{
        var pic=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);var stream=new ByteArrayOutputStream();
        ImageIO.write(pic,"jpeg",stream);return Base64.getEncoder().encodeToString(stream.toByteArray());
    }
    final class Host implements PhoneHub.Host{
        final Map<UUID,List<JsonObject>> packets=new HashMap<>();boolean ready=true,active;
        UUID speaker,mute;
        public boolean voiceReady(UUID p){return ready;}
        public String name(UUID p){return p.equals(a)?"Alice":p.equals(b)?"Bob":"Charlie";}
        public boolean startVoice(UUID a,UUID b){return active=ready;}
        public void endVoice(UUID id){active=false;}
        public void mute(UUID id,boolean on){mute=on?id:null;}
        public void speaker(UUID id,boolean on){speaker=on?id:null;}
        public void send(UUID id,byte[] bytes){packets.computeIfAbsent(id,p->new ArrayList<>()).add(PhoneWire.decode(bytes));}
        long count(UUID id,String op){return packets.getOrDefault(id,List.of()).stream()
                .filter(p->op.equals(PhoneWire.text(p,"op"))).count();}
        JsonObject last(UUID id,String op){var list=packets.getOrDefault(id,List.of());for(int i=list.size()-1;i>=0;i--)
            if(op.equals(PhoneWire.text(list.get(i),"op")))return list.get(i);return null;}
    }
}
