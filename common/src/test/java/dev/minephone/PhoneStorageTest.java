package dev.minephone;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PhoneStorageTest {
    @TempDir Path world;
    final UUID a=UUID.randomUUID(), b=UUID.randomUUID(), c=UUID.randomUUID();
    final AtomicLong now=new AtomicLong(1_000_000);
    final Harness host=new Harness();
    PhoneHub hub;

    @Test void restartPreservesNicknamesContactsOfflinePhotoAndReceipts() throws Exception {
        start();online(a,b,c);
        assertFalse(host.last(a,"contacts").has("selfNumber"));
        assertFalse(contact(a,b).has("number"));
        assertEquals(b,PhoneWire.uuid(lookup("  @bOB  ").getAsJsonObject(),"id"));
        var rename=p("contact",b);rename.addProperty("action","rename");rename.addProperty("alias","Боб");send(a,rename);
        var fav=p("contact",b);fav.addProperty("action","favorite");fav.addProperty("enabled",true);send(a,fav);
        offline(b);now.addAndGet(500);
        assertFalse(PhoneWire.flag(lookup("BOB").getAsJsonObject(),"online"));
        var text=p("text",b);text.addProperty("text","Привет, мир!");
        send(a,text);assertFalse(PhoneWire.flag(host.last(a,"message"),"delivered"));
        now.addAndGet(500);
        var photo=p("photo",b);String encoded=PhoneHubTest.jpeg(480,360);photo.addProperty("data",encoded);
        send(a,photo);assertEquals("photo",PhoneWire.text(host.last(a,"message"),"kind"));assertNull(host.last(c,"message"));
        restart();online(a,c,b);
        assertEquals("Bob",PhoneWire.text(contact(a,b),"name"));
        JsonObject contact=contact(a,b);assertEquals("Боб",PhoneWire.text(contact,"alias"));assertTrue(PhoneWire.flag(contact,"favorite"));
        assertEquals(2,contact(b,a).get("unread").getAsInt());
        send(c,p("history",b));assertEquals(0,history(c).size());
        send(b,p("history",a));assertEquals(2,history(b).size());
        assertEquals(encoded,PhoneWire.text(history(b).get(1).getAsJsonObject(),"data"));
        assertTrue(PhoneWire.flag(history(b).get(1).getAsJsonObject(),"delivered"));
        send(b,p("read",a));assertTrue(PhoneWire.flag(host.last(a,"receipt"),"read"));
        assertEquals(0,contact(b,a).get("unread").getAsInt());
        send(b,p("delete_history",a));assertEquals(0,history(b).size());
        send(a,p("history",b));assertEquals(2,history(a).size());
        restart();online(a,b);
        send(b,p("history",a));assertEquals(0,history(b).size());
        hub.stop();
    }

    @Test void historicalNicknameCollisionUsesLiveIdentityAndNeverGuessesOffline(){
        start();host.names.put(c,"bOB");online(a,b,c);
        assertTrue(lookup("bob").isJsonNull());
        now.addAndGet(600);offline(c);
        assertEquals(b,PhoneWire.uuid(lookup("Bob").getAsJsonObject(),"id"));
        now.addAndGet(600);offline(b);
        assertTrue(lookup("bob").isJsonNull());
        now.addAndGet(600);
        assertTrue(lookup("Alice").isJsonNull());
        now.addAndGet(600);
        assertTrue(lookup("Bo").isJsonNull());
        hub.stop();
    }

    @Test void upgradeFromV1RetainsIdentityAliasChatAndRecentsThenWritesNoNumbers() throws Exception {
        Path directory=world.resolve("directory.bin");
        try(var out=new DataOutputStream(Files.newOutputStream(directory))){
            out.writeInt(0x534d5048);out.writeInt(1);out.writeLong(1);out.writeInt(2);
            legacyAccount(out,a,"Alice","1234567",b);
            legacyAccount(out,b,"Bob","7654321",null);
            out.writeInt(1);
            var pair=PhoneStorage.Pair.of(a,b);
            writeId(out,pair.a());writeId(out,pair.b());out.writeLong(0);out.writeLong(0);out.writeInt(1);
            out.writeLong(1);writeId(out,a);writeId(out,b);out.writeBoolean(false);
            byte[] text="Старое сообщение".getBytes(StandardCharsets.UTF_8);
            out.writeInt(text.length);out.write(text);out.writeLong(100);out.writeLong(100);out.writeLong(0);
        }
        start();online(a);
        assertEquals(b,PhoneWire.uuid(lookup("bob").getAsJsonObject(),"id"));
        assertEquals("Боб",PhoneWire.text(contact(a,b),"alias"));
        assertTrue(PhoneWire.flag(contact(a,b),"favorite"));
        send(a,p("history",b));assertEquals("Старое сообщение",PhoneWire.text(history(a).get(0).getAsJsonObject(),"text"));
        send(a,PhoneWire.packet("recents"));
        JsonObject recent=host.last(a,"recents").getAsJsonArray("calls").get(0).getAsJsonObject();
        assertEquals(b,PhoneWire.uuid(recent,"peer"));assertFalse(recent.has("number"));
        var text=p("text",b);text.addProperty("text","Новое сообщение");send(a,text);
        restart();
        try(var in=new DataInputStream(Files.newInputStream(directory))){
            assertEquals(0x534d5048,in.readInt());assertEquals(2,in.readInt());
        }
        String bytes=new String(Files.readAllBytes(directory),StandardCharsets.ISO_8859_1);
        assertFalse(bytes.contains("1234567"));assertFalse(bytes.contains("7654321"));
        online(a,b);send(a,p("history",b));assertEquals(2,history(a).size());
        assertEquals("Боб",PhoneWire.text(contact(a,b),"alias"));
        hub.stop();
    }

    private static void legacyAccount(DataOutputStream out,UUID id,String name,String oldNumber,UUID contact) throws IOException {
        writeId(out,id);out.writeUTF(name);out.writeUTF(oldNumber);
        out.writeBoolean(true);out.writeBoolean(true);out.writeBoolean(true);
        out.writeInt(contact==null?0:1);
        if(contact!=null){
            writeId(out,contact);out.writeUTF("Боб");out.writeBoolean(true);out.writeBoolean(true);out.writeBoolean(false);
        }
        out.writeInt(contact==null?0:1);
        if(contact!=null){
            writeId(out,contact);out.writeUTF("ended");out.writeBoolean(true);out.writeBoolean(true);out.writeLong(100);
        }
    }

    private static void writeId(DataOutputStream out,UUID id) throws IOException{
        out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());
    }

    @Test void blockPersistsAndPreventsMessagesCallsAndTypingWithoutNotifyingBlockedParty(){
        start();online(a,b);
        var block=p("contact",a);block.addProperty("action","block");block.addProperty("enabled",true);send(b,block);
        restart();online(a,b);
        assertTrue(PhoneWire.flag(contact(b,a),"blocked"));
        var text=p("text",b);text.addProperty("text","not allowed");send(a,text);
        assertNotNull(host.last(a,"error"));assertNull(host.last(b,"message"));
        send(a,p("call",b));assertNull(host.last(b,"call"));
        send(a,p("typing",b));assertNull(host.last(b,"typing"));
        send(a,PhoneWire.packet("recents"));assertEquals("unavailable",host.last(a,"recents").getAsJsonArray("calls")
            .get(0).getAsJsonObject().get("result").getAsString());
        hub.stop();
    }

    @Test void readSettingKeepsUnreadZeroButDoesNotDiscloseReceipt(){
        start();online(a,b);
        var settings=PhoneWire.packet("settings");settings.addProperty("readReceipts",false);send(b,settings);
        var text=p("text",b);text.addProperty("text","not disclose");send(a,text);send(b,p("read",a));
        assertNull(host.last(a,"receipt"));assertEquals(0,contact(b,a).get("unread").getAsInt());
        send(a,p("history",b));assertFalse(PhoneWire.flag(history(a).get(0).getAsJsonObject(),"read"));
        hub.stop();
    }

    @Test void authenticatedJoinRegistersEvenBeforeHelloAndNeverSendsToAnUnhandshakenPlayer(){
        start();online(a);host.online.add(b);hub.join(b);
        var text=p("text",b);text.addProperty("text","delivered after hello");send(a,text);
        assertNull(host.last(b,"message"));
        online(b);assertNotNull(host.last(b,"message"));
        hub.stop();
    }

    @Test void rosterTracksVanillaJoinsVoiceAndLeavesWithoutDeletingMailOrAliases(){
        start();online(a);
        host.online.add(b);hub.join(b);

        var beforeHello=contact(a,b);
        assertTrue(PhoneWire.flag(beforeHello,"present"));
        assertFalse(PhoneWire.flag(beforeHello,"online"));
        assertFalse(PhoneWire.flag(beforeHello,"voice"));

        var rename=p("contact",b);rename.addProperty("action","rename");rename.addProperty("alias","Old friend");
        send(a,rename);
        var message=p("text",b);message.addProperty("text","See you soon");send(a,message);
        assertNull(host.last(b,"message"));

        online(b);
        var afterHello=contact(a,b);
        assertTrue(PhoneWire.flag(afterHello,"present"));
        assertTrue(PhoneWire.flag(afterHello,"online"));
        assertTrue(PhoneWire.flag(afterHello,"voice"));
        assertNotNull(host.last(b,"message"));
        host.noVoice.add(b);now.addAndGet(1000);hub.tick();
        var withoutVoice=contact(a,b);
        assertTrue(PhoneWire.flag(withoutVoice,"present"));
        assertTrue(PhoneWire.flag(withoutVoice,"online"));
        assertFalse(PhoneWire.flag(withoutVoice,"voice"));

        offline(b);
        var saved=contact(a,b);
        assertFalse(PhoneWire.flag(saved,"present"));
        assertFalse(PhoneWire.flag(saved,"online"));
        assertEquals("Old friend",PhoneWire.text(saved,"alias"));
        send(a,p("history",b));assertEquals(1,history(a).size());

        host.online.add(c);hub.join(c);
        assertTrue(PhoneWire.flag(contact(a,c),"present"));
        offline(c);
        assertThrows(AssertionError.class,()->contact(a,c));
        hub.stop();
    }

    @Test void corruptedStoreIsNotSilentlyOverwritten() throws Exception {
        Path file=world.resolve("directory.bin");byte[] wrong={1,2,3,4};Files.write(file,wrong);
        start();online(a);assertNull(host.last(a,"contacts"));assertNotNull(host.last(a,"error"));hub.stop();
        assertArrayEquals(wrong,Files.readAllBytes(file));
    }

    @Test void voiceCanUpgradeOnlyByPeerConsentAndServerMayForbidVideo(){
        start();online(a,b,c);send(a,p("call",b));UUID id=PhoneWire.uuid(host.last(b,"call"),"id");
        send(b,PhoneHubTest.control("accept",id,true));assertFalse(PhoneWire.flag(host.last(a,"call"),"video"));
        send(a,PhoneHubTest.control("video_request",id,true));assertTrue(PhoneWire.flag(host.last(b,"call"),"remoteVideoRequest"));
        send(c,PhoneHubTest.control("video_accept",id,true));send(a,PhoneHubTest.control("video_accept",id,true));
        assertFalse(PhoneWire.flag(host.last(a,"call"),"video"));
        send(b,PhoneHubTest.control("video_accept",id,true));assertTrue(PhoneWire.flag(host.last(a,"call"),"video"));
        send(a,PhoneHubTest.control("video_off",id,true));assertFalse(PhoneWire.flag(host.last(a,"call"),"video"));
        host.video=false;send(a,PhoneHubTest.control("video_request",id,true));
        assertFalse(PhoneWire.flag(host.last(a,"call"),"videoRequest"));
        send(b,PhoneHubTest.control("end",id,false));send(a,PhoneWire.packet("recents"));
        assertEquals("ended",PhoneWire.text(host.last(a,"recents").getAsJsonArray("calls").get(0).getAsJsonObject(),"result"));
        hub.stop();
    }

    @Test void retryOfAcknowledgedPhotoIsIdempotentAndOnlySenderSeesTheAck() throws Exception {
        start();online(a,b,c);
        var photo=p("photo",b);UUID transfer=UUID.randomUUID();
        photo.addProperty("transfer",transfer.toString());
        photo.addProperty("data",PhoneHubTest.jpeg(480,360));
        send(a,photo);
        var first=host.last(a,"photo_ack");
        assertTrue(PhoneWire.flag(first,"accepted"));assertEquals(transfer,PhoneWire.uuid(first,"transfer"));
        assertNull(host.last(b,"photo_ack"));assertNull(host.last(c,"photo_ack"));
        now.addAndGet(2400);send(a,photo);
        assertEquals(PhoneWire.text(first,"id"),PhoneWire.text(host.last(a,"photo_ack"),"id"));
        send(b,p("history",a));assertEquals(1,history(b).size());
        hub.stop();
    }

    void start(){hub=new PhoneHub(host,now::get,world);}
    void restart(){hub.stop();host.online.clear();host.packets.clear();now.addAndGet(1000);start();}
    void online(UUID... players){for(UUID id:players){host.online.add(id);hub.join(id);send(id,PhoneWire.packet("hello"));}}
    void offline(UUID id){hub.leave(id);host.online.remove(id);}
    void send(UUID from,JsonObject q){hub.receive(from,PhoneWire.encode(q));}
    JsonElement lookup(String query){
        var q=PhoneWire.packet("lookup");q.addProperty("nickname",query);send(a,q);
        var result=host.last(a,"lookup");
        assertEquals(PhoneWire.nickname(query),PhoneWire.text(result,"nickname"));
        return result.has("contact")?result.get("contact"):JsonNull.INSTANCE;
    }
    JsonObject contact(UUID self,UUID peer){for(var q:host.last(self,"contacts").getAsJsonArray("players")){
        if(peer.equals(PhoneWire.uuid(q.getAsJsonObject(),"id")))return q.getAsJsonObject();}throw new AssertionError("Missing contact");}
    JsonArray history(UUID id){return host.last(id,"history").getAsJsonArray("messages");}
    static JsonObject p(String op,UUID peer){return PhoneHubTest.request(op,peer);}

    final class Harness implements PhoneHub.Host {
        final Set<UUID> online=new HashSet<>(),noVoice=new HashSet<>();
        final Map<UUID,String> names=new HashMap<>();
        final Map<UUID,List<JsonObject>> packets=new HashMap<>();
        boolean video=true;
        public String name(UUID id){return !online.contains(id)?null:names.getOrDefault(id,id.equals(a)?"Alice":id.equals(b)?"Bob":"Charlie");}
        public boolean videoAllowed(){return video;}
        public boolean voiceReady(UUID id){return !noVoice.contains(id);}
        public boolean startVoice(UUID x,UUID y){return true;}
        public void endVoice(UUID x){}
        public void mute(UUID x,boolean state){}
        public void speaker(UUID x,boolean state){}
        public void send(UUID to,byte[] payload){packets.computeIfAbsent(to,k->new ArrayList<>()).add(PhoneWire.decode(payload));}
        JsonObject last(UUID id,String op){
            var list=packets.getOrDefault(id,List.of());for(int i=list.size()-1;i>=0;i--)
                if(op.equals(PhoneWire.text(list.get(i),"op")))return list.get(i);
            return null;
        }
    }
}
