package dev.minephone.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.KeyMapping;
import dev.minephone.PhoneWire;
import dev.minephone.voice.PhoneVoice;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Client-only session state. Packets are marshalled to the Minecraft thread. */
public final class PhoneClient {
    private static final int MAX_MESSAGES = 60, MAX_THREADS = 16;
    private static final int PHOTO_CHARS=4*((PhoneWire.MAX_PHOTO+2)/3), FRAME_CHARS=4*((PhoneWire.MAX_FRAME+2)/3);
    private static Minecraft mc() { return Minecraft.getInstance(); }
    public record Contact(UUID id, String name, boolean voice,boolean online,
                          boolean phone,boolean saved,String alias,boolean favorite,boolean blocked,int unread) {
        public String displayName(){return alias.isEmpty()?name:alias;}
    }
    public record Message(UUID from, UUID to, String kind, String text, String data, long time,
                          String id,boolean delivered,boolean read) {}
    public record Recent(UUID peer,String name,boolean video,String state,long time,boolean outgoing) {}
    public record Call(UUID id, UUID peer, String name, String mode, boolean video,
                       boolean mute, boolean speaker, boolean camera, boolean remoteCamera, boolean remoteSpeaker,
                       boolean videoRequest,boolean remoteVideoRequest) {
        boolean active() { return mode.equals("active"); }
    }
    static final List<Contact> contacts = new ArrayList<>();
    private static final Map<UUID, List<Message>> threads = new LinkedHashMap<>(16, .75f, true);
    private static final Set<UUID> raised = new HashSet<>();
    static Call call;
    static String lookupNickname="";
    static Contact lookupResult;
    static boolean lookupPending,lookupAnswered,connected,voiceAvailable;
    static long callStarted,typingUntil, lookupUntil;
    static UUID typingPeer;
    static final List<Recent> recents=new ArrayList<>();
    private static KeyMapping toggleKey,acceptKey,declineKey;
    public static void keys(KeyMapping open, KeyMapping accept, KeyMapping decline){toggleKey=open;acceptKey=accept;declineKey=decline;}
    public static boolean isToggleKey(int key,int scan){return toggleKey!=null&&toggleKey.matches(key,scan);}
    public static void quickResponse(boolean accept){
        if(call!=null&&"ringing".equals(call.mode))callCommand(accept?"accept":"reject");
    }
    static UUID selected;
    static String remoteFrame = "", stagedPhoto = "", toast = "";
    static String photoStatus="";
    private static String transferData="";
    private static UUID transferId,transferPeer;
    private static long transferUntil;
    static String photoStatus(UUID peer){return peer!=null&&peer.equals(transferPeer)?photoStatus:"";}
    static boolean canRetryPhoto(){return "failed".equals(photoStatus)&&selected!=null&&selected.equals(transferPeer)&&!transferData.isEmpty();}
    private static long toastUntil, pictureUntil, nextRing,nextRefresh;
    private static boolean hello;
    private static boolean open;
    private static boolean pausedForPicture;
    private static PhoneScreen inHand;
    private static Consumer<byte[]> sender = bytes -> {};

    private PhoneClient() {}
    public static void setSender(Consumer<byte[]> action) { sender = action == null ? bytes -> {} : action; }
    public static boolean hasLocalPhone() { return open; }
    public static boolean handheld() { return inHand!=null; }
    public static boolean focusedMedia(){return mc().screen instanceof PhoneScreen phone&&phone.canCarry();}
    static boolean retaining(PhoneScreen screen) { return inHand==screen; }
    static String toggleLabel(){ return toggleKey==null?"G":toggleKey.getTranslatedKeyMessage().getString(); }
    public static boolean isRaised(UUID id) { return id!=null&&(id.equals(me()) ? open : raised.contains(id)); }

    public static void tick() {
        if (mc().player == null || mc().level == null) {
            if (hello) disconnect();
            return;
        }
        if (!hello) {
            hello = true;
            send("hello");
        }
        var prefs=PhoneSettings.get();
        PhoneDisplay.configure((float)prefs.scale,(float)prefs.offsetX,(float)prefs.offsetY,(float)prefs.animation,(float)prefs.brightness);
        PhoneVoice.setCallVolume(prefs.callVolume);
        long refreshAt=System.currentTimeMillis();
        if(open&&refreshAt>=nextRefresh){nextRefresh=refreshAt+15_000;refresh();}
        if (pausedForPicture && pictureUntil < System.currentTimeMillis()) {
            pausedForPicture=false;PhoneMedia.cancelPhoto();
            notice(tr("Не удалось снять кадр","Could not capture a photo"));
            if(inHand==null&&!(mc().screen instanceof PhoneScreen))closed();
        }
        if(inHand!=null&&!inHand.canCarry())closeHandheld();
        if (inHand==null && open && !(mc().screen instanceof PhoneScreen)) closed();
        long now=System.currentTimeMillis();
        if(call!=null&&now>=nextRing&&("ringing".equals(call.mode)||"outgoing".equals(call.mode))) {
            nextRing=now+2050L;
            if(!prefs.doNotDisturb){sound("ringing".equals(call.mode)?"ring":"ringback");PhoneDisplay.ring();}
        }
        if(typingUntil<now)typingPeer=null;
        if(lookupUntil<now)lookupPending=false;
        if("pending".equals(photoStatus)&&transferUntil<now){
            photoStatus="failed";notice(tr("Фото не подтверждено. Можно повторить.","The photo wasn't confirmed. You can retry."));
        }
        if (toastUntil < now) toast = "";
    }

    public static void toggle() {
        if (mc().player == null || mc().level == null) return;
        if (mc().screen instanceof PhoneScreen phone) {
            if(phone.canCarry())inHand=phone;
            // No Screen means normal Minecraft input, including attacks, use and hotbar.
            mc().setScreen(null);
            return;
        }
        if (mc().screen != null) return;
        if (inHand!=null) {
            PhoneScreen phone=inHand;
            inHand=null;
            if(phone.canCarry()){mc().setScreen(phone);return;}
            phone.dispose();closed();
        }
        if(pausedForPicture)return;
        if (!hello) { hello = true; send("hello"); }
        open = true;
        sound("open");
        send("pose", o -> o.addProperty("open", true));
        send("contacts");
        if (selected != null) history(selected);
        mc().setScreen(new PhoneScreen());
    }

    private static void closeHandheld(){
        PhoneScreen phone=inHand;
        inHand=null;
        if(phone!=null)phone.dispose();
        closed();
    }

    static void closed() {
        if (!open || inHand!=null) return;
        open = false;
        previewCamera(false);sound("lock");
        send("pose", o -> o.addProperty("open", false));
    }

    public static void disconnect() {
        if(inHand!=null){inHand.dispose();inHand=null;}
        contacts.clear(); threads.clear(); raised.clear();recents.clear();
        call = null; selected = null; pausedForPicture = false;
        remoteFrame = stagedPhoto = toast = "";
        open = hello = connected = lookupPending = lookupAnswered = voiceAvailable = false;
        lookupNickname=photoStatus=transferData="";transferId=transferPeer=null;transferUntil=0;lookupResult=null;typingPeer=null;callStarted=0;typingUntil=lookupUntil=0;
        PhoneMedia.reset();PhoneGallery.reset();PhoneDisplay.reset();PhoneNotifications.reset();
    }

    public static void packet(byte[] bytes) { receive(bytes); }
    public static void receive(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > PhoneWire.MAX_PACKET) return;
        byte[] safe = bytes.clone();
        mc().execute(() -> {
            if (mc().level == null) return;
            try {
                var root = PhoneWire.decode(safe);
                if(root!=null)receive(root);
            } catch (RuntimeException invalid) { /* Bad server packet is ignored. */ }
        });
    }

    static void refresh() { send("contacts"); }
    static void lookup(String value){
        String nickname=PhoneWire.nickname(value);
        if(nickname.isEmpty()||lookupPending)return;
        lookupNickname=nickname;lookupResult=null;lookupAnswered=false;
        lookupPending=true;lookupUntil=System.currentTimeMillis()+2500;
        send("lookup",o->o.addProperty("nickname",nickname));
    }
    static void contact(UUID peer,String action,String alias,boolean enabled){
        if(peer==null)return;
        send("contact",o->{o.addProperty("peer",peer.toString());o.addProperty("action",action);
            if(alias!=null)o.addProperty("alias",alias);o.addProperty("enabled",enabled);});
    }
    static void read(UUID peer){peer("read",peer);}
    static void typing(UUID peer,boolean enabled){
        if(peer!=null)send("typing",o->{o.addProperty("peer",peer.toString());o.addProperty("enabled",enabled);});
    }
    static void deleteHistory(UUID peer){peer("delete_history",peer);}
    static void requestRecents(){send("recents");}
    static void privacy(boolean calls,boolean messages,boolean receipts){
        send("settings",o->{o.addProperty("allowCalls",calls);o.addProperty("allowMessages",messages);o.addProperty("readReceipts",receipts);});
    }
    static void previewCamera(boolean enabled){PhoneMedia.setPreview(enabled,PhoneMedia.front());}
    private static void peer(String action,UUID peer){
        if(peer!=null)send(action,o->o.addProperty("peer",peer.toString()));
    }
    static void history(UUID peer) { selected = peer; send("history", o -> o.addProperty("peer", peer.toString())); }
    static List<Message> conversation() {
        var list = selected == null ? null : threads.get(selected);
        return list == null ? List.of() : List.copyOf(list);
    }
    static String name(UUID id) {
        return contacts.stream().filter(c -> c.id.equals(id)).map(Contact::displayName).findFirst()
                .orElseGet(() -> lookupResult!=null&&lookupResult.id.equals(id)?lookupResult.displayName()
                        : call!=null&&call.peer.equals(id)?call.name:tr("Игрок","Player"));
    }
    static UUID me() { return mc().player == null ? null : mc().player.getUUID(); }

    static void text(String value) {
        UUID peer = selected;
        if(peer==null||value==null)return;
        String clean=PhoneWire.message(value);
        if(clean.isBlank())return;
        send("text", o -> {o.addProperty("peer", peer.toString()); o.addProperty("text", clean);});
    }

    static void flipCamera(){
        PhoneMedia.setFront(!PhoneMedia.front());
    }

    static void takePhoto() {
        if (pausedForPicture) return;
        pausedForPicture = true;
        pictureUntil = System.currentTimeMillis()+3500L;
        UUID owner = me();
        var screen=mc().screen;
        PhoneDisplay.shutter();
        PhoneMedia.requestPhoto(data -> mc().execute(() -> {
            if (!pausedForPicture || !java.util.Objects.equals(owner, me()) || me() == null) return;
            pausedForPicture = false;
            if (data == null || !PhoneWire.jpeg(data,false)) notice(tr("Не удалось снять кадр", "Could not capture a photo"));
            else {
                PhoneGallery.save(data);
                sound("shutter");
                if(mc().screen==screen&&screen instanceof PhoneScreen phone&&phone.liveCameraPage()){
                    stagedPhoto=data;
                    PhoneCameraInput.release(phone);
                }
            }
            if (inHand==null&&!(mc().screen instanceof PhoneScreen)) closed();
        }));
    }

    static void sharePhoto() {String data=stagedPhoto; if(selected!=null&&!data.isBlank()&&share(data))stagedPhoto="";}
    static boolean share(String data) {
        UUID peer=selected;
        if(peer==null||data==null||"pending".equals(photoStatus)||!PhoneWire.jpeg(data,false))return false;
        transferId=UUID.randomUUID();transferPeer=peer;transferData=data;
        sendPhoto();
        return true;
    }
    static void retryPhoto(){if(canRetryPhoto())sendPhoto();}
    private static void sendPhoto(){
        photoStatus="pending";transferUntil=System.currentTimeMillis()+10_000;
        send("photo",o->{o.addProperty("peer",transferPeer.toString());o.addProperty("transfer",transferId.toString());o.addProperty("data",transferData);});
    }

    static void dial(boolean video) {
        UUID peer = selected;
        if (peer == null || call != null) return;
        send("call", o -> {o.addProperty("peer", peer.toString()); o.addProperty("video", video);});
    }

    static void callCommand(String op) {
        Call c = call;
        if (c != null) send(op, o -> o.addProperty("id", c.id.toString()));
    }

    static void switchCall(String op, boolean value) {
        Call c = call;
        if (c != null && c.active()) send(op.equals("video")?(value?"video_request":"video_off"):op, o -> {
            o.addProperty("id", c.id.toString()); o.addProperty("enabled", value);
        });
    }

    private static void receive(JsonObject o) {
        switch (str(o, "op", 24)) {
            case "contacts" -> {
                contacts.clear();connected=true;voiceAvailable=flag(o,"voiceAvailable");
                var pref=PhoneSettings.get();
                pref.allowCalls=flag(o,"allowCalls");pref.allowMessages=flag(o,"allowMessages");pref.readReceipts=flag(o,"readReceipts");
                for (JsonElement e : array(o, "players")) {
                    if (contacts.size() >= 256) break;
                    if (!e.isJsonObject()) continue;
                    Contact c=contactRow(e.getAsJsonObject());
                    if(c!=null&&!c.id.equals(me()))contacts.add(c);
                }
                if(lookupResult!=null){
                    Contact old=lookupResult;
                    lookupResult=contacts.stream().filter(c->c.id.equals(old.id)).findFirst().orElseGet(
                            ()->new Contact(old.id,old.name,false,false,false,old.saved,old.alias,old.favorite,old.blocked,old.unread));
                }
            }
            case "lookup" -> {
                if(lookupNickname.isEmpty()||!lookupNickname.equalsIgnoreCase(str(o,"nickname",48)))return;
                lookupPending=false;lookupAnswered=true;var c=o.get("contact");
                lookupResult=c!=null&&c.isJsonObject()?contactRow(c.getAsJsonObject()):null;
            }
            case "recents" -> {
                recents.clear();
                for (var e:array(o,"calls")){
                    if(!e.isJsonObject()||recents.size()>=96)continue;
                    var r=e.getAsJsonObject();UUID id=uuid(r,"peer");if(id==null)continue;
                    recents.add(new Recent(id,str(r,"name",48),flag(r,"video"),str(r,"result",16),
                            number(r,"time"),flag(r,"outgoing")));
                }
            }
            case "typing" -> {
                UUID from=uuid(o,"from");
                if(from!=null&&flag(o,"enabled")){typingPeer=from;typingUntil=System.currentTimeMillis()+2500;}
                else if(from!=null&&from.equals(typingPeer))typingPeer=null;
            }
            case "receipt" -> {
                UUID peer=uuid(o,"peer");if(peer==null)return;
                var thread=threads.get(peer);
                if(thread!=null)for(int i=0;i<thread.size();i++){
                    Message m=thread.get(i);
                    if(m.from.equals(me())&&m.id.equals(str(o,"id",20))){
                        thread.set(i,new Message(m.from,m.to,m.kind,m.text,m.data,m.time,m.id,
                                m.delivered||flag(o,"delivered"),m.read||flag(o,"read")));break;
                    }
                }
            }
            case "photo_ack" -> {
                UUID id=uuid(o,"transfer");
                if(id==null||!id.equals(transferId))return;
                if(flag(o,"accepted")){
                    transferData="";photoStatus="sent";notice(tr("Фото отправлено","Photo sent"));
                }else{
                    photoStatus="failed";
                    notice(serverText(o,"code","message",tr("Не удалось отправить фото","Photo could not be sent")));
                }
            }
            case "history" -> {
                UUID peer = uuid(o, "peer");
                if (peer == null) return;
                List<Message> list = new ArrayList<>();
                for (JsonElement e : array(o, "messages")) {
                    if (e.isJsonObject()) { Message m = message(e.getAsJsonObject()); if (m != null) list.add(m); }
                    if (list.size() == MAX_MESSAGES) break;
                }
                put(peer, list);
            }
            case "message" -> {
                Message m = message(o);
                if (m == null) return;
                boolean own = m.from.equals(me());
                UUID peer = own ? m.to : m.from;
                if (!own && !m.to.equals(me())) return;
                var list = new ArrayList<>(threads.getOrDefault(peer,List.of()));
                if(!m.id.isEmpty()&&list.stream().anyMatch(previous->previous.id.equals(m.id)))return;
                list.add(m); put(peer,list);
                if(own)sound("send");
                else{
                    var pref=PhoneSettings.get();
                    if(pref.autoPhotos&&"photo".equals(m.kind))PhoneGallery.save(m.data);
                    if(!pref.doNotDisturb){
                        sound("message");
                        PhoneNotifications.message(peer,"photo".equals(m.kind));
                    }
                }
            }
            case "call" -> {
                UUID id = uuid(o,"id"), peer = uuid(o,"peer");
                String mode = str(o,"mode",16);
                if (mode.equals("ended")) {
                    if (call != null && id != null && !call.id.equals(id)) return;
                    call = null;callStarted=0; remoteFrame = "";
                    sound("ended");requestRecents();
                    PhoneMedia.setVideo(null);
                    notice(serverText(o,"reasonCode","reason",tr("Вызов завершён","Call ended")));
                    return;
                }
                if (id == null || peer == null || !(mode.equals("active") || mode.equals("outgoing") || mode.equals("ringing"))) return;
                if (call == null || !call.id.equals(id)) {remoteFrame = ""; nextRing=0L;}
                Call previous=call;
                call = new Call(id,peer,str(o,"name",48),mode,flag(o,"video"),flag(o,"mute"),
                        flag(o,"speaker"),flag(o,"camera"),flag(o,"remoteCamera"),flag(o,"remoteSpeaker"),
                        flag(o,"videoRequest"),flag(o,"remoteVideoRequest"));
                if(!call.active())callStarted=0;
                else if(callStarted==0||previous==null||!previous.id.equals(id))callStarted=System.currentTimeMillis();
                if(previous!=null&&previous.speaker!=call.speaker)sound("speaker");
                if (!call.remoteCamera) remoteFrame = "";
                if (mode.equals("ringing") && !(mc().screen instanceof PhoneScreen) && !PhoneSettings.get().doNotDisturb){
                    String up=acceptKey==null?"J":acceptKey.getTranslatedKeyMessage().getString();
                    String down=declineKey==null?"K":declineKey.getTranslatedKeyMessage().getString();
                    overlay(tr("Входящий звонок: ", "Incoming call: ") + call.name
                            + tr(" · Принять: ", " · Accept: ")+up+tr(" · Отклонить: "," · Decline: ")+down);
                }
                if (call.active() && call.video && call.camera) {
                    final UUID session = id;
                    if(previous==null||!previous.id.equals(id)||!previous.camera)
                        PhoneMedia.setVideo(data -> mc().execute(() -> {
                        if (call == null || !call.active() || !call.camera || !call.id.equals(session) || data == null || data.isBlank()) return;
                        send("frame", x -> {x.addProperty("id",session.toString()); x.addProperty("data",data);});
                    }));
                } else PhoneMedia.setVideo(null);
            }
            case "frame" -> {
                Call c = call;
                if (c != null && c.active() && c.video && c.remoteCamera && c.id.equals(uuid(o,"id")))
                    remoteFrame = str(o,"data",FRAME_CHARS);
            }
            case "pose" -> {
                UUID player = uuid(o,"player");
                if (player != null) {
                    if (!flag(o,"open")) raised.remove(player);
                    else if (raised.size()<512) raised.add(player);
                }
            }
            case "error" -> {sound("busy");notice(serverText(o,"code","message",tr("Ошибка телефона","Phone request failed")));}
            default -> {}
        }
    }

    private static void put(UUID peer, List<Message> list) {
        while (list.size() > MAX_MESSAGES) list.remove(0);
        threads.put(peer,list);
        while (threads.size()>MAX_THREADS) threads.remove(threads.keySet().iterator().next());
    }

    private static Message message(JsonObject o) {
        UUID from=uuid(o,"from"), to=uuid(o,"to");
        if (from == null || to == null) return null;
        String kind=str(o,"kind",8);
        if (!kind.equals("text") && !kind.equals("photo")) return null;
        long time;
        try { time = o.get("time").getAsLong(); } catch (RuntimeException ignored) { time = 0; }
        return new Message(from,to,kind,str(o,"text",PhoneWire.MAX_TEXT*2),str(o,"data",PHOTO_CHARS),time,
                str(o,"id",20),flag(o,"delivered"),flag(o,"read"));
    }
    private static String serverText(JsonObject o,String code,String word,String fallback){
        String original=str(o,word,160);
        if(mc().getLanguageManager().getSelected().equals("ru_ru")){
            if(!original.isEmpty())return original;
            return switch(str(o,code,32)){
                case "rate_limit"->"Подожди немного перед отправкой следующего фото.";
                case "message_forbidden"->"Нельзя отправить сообщение этому игроку.";
                case "message_invalid"->"Снимок пустой или слишком большой.";
                default->fallback;
            };
        }
        return switch(str(o,code,32)){
            case "rate_limit"->"Wait a moment before sending another photo.";
            case "storage_unavailable"->"The phone directory is unavailable.";
            case "contact_limit"->"Your contacts list is full.";
            case "call_ended"->"Call ended.";
            case "message_forbidden"->"You can't send a message to this player.";
            case "message_invalid"->"Message is empty or too large.";
            case "player_unavailable"->"This player is unavailable.";
            case "busy"->"The line is busy.";
            case "voice_required"->"Both players need to be connected to Simple Voice Chat.";
            case "video_disabled"->"Video calls are disabled on this server.";
            case "player_left"->"The player disconnected.";
            case "voice_failed"->"Could not connect the voice call.";
            case "call_rejected"->"Call declined.";
            case "no_answer"->"No answer.";
            case "voice_lost"->"The voice connection was lost.";
            default->fallback;
        };
    }
    private static Contact contactRow(JsonObject c){
        UUID id=uuid(c,"id"); if(id==null)return null;
        boolean phone=flag(c,"online");
        boolean online=c.has("present")?flag(c,"present"):phone;
        return new Contact(id,str(c,"name",48),flag(c,"voice"),online,phone,
                flag(c,"saved"),str(c,"alias",48),flag(c,"favorite"),flag(c,"blocked"),(int)Math.min(1000,Math.max(0,number(c,"unread"))));
    }
    private static long number(JsonObject o,String key){
        try{return o.get(key).getAsLong();}catch(RuntimeException ex){return 0;}
    }
    static void sound(String event){
        var prefs=PhoneSettings.get();if(prefs.silent||prefs.ringVolume<=0)return;
        String name=switch(event){
            case "ring"->"ring_"+prefs.ringtone;
            case "tap","lock","unlock","open","send","ringback","ended","busy","shutter","speaker","message"->event;
            default->"tap";
        };
        var location=new ResourceLocation("smartphone",name);
        mc().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(location),1,(float)prefs.ringVolume));
    }
    static void notice(String text) { toast = text; toastUntil = System.currentTimeMillis()+4500; }
    private static void overlay(String text){notice(text);}
    public static void renderHud(GuiGraphics g){
        if(mc().player==null)return;
        if(inHand!=null&&mc().screen==null&&inHand.canCarry())inHand.renderCarried(g,mc().getFrameTime());
        PhoneNotifications.render(g);
        if(mc().screen instanceof PhoneScreen)return;
        boolean urgent=call!=null&&call.mode.equals("ringing")&&!PhoneSettings.get().doNotDisturb;
        boolean active=call!=null&&call.active();
        if(!urgent&&!active&&toast.isEmpty())return;
        String text=toast, details="";
        int tint=0xff67a6ff;
        if(urgent){
            text=tr("Входящий: ","Incoming: ")+call.name;
            String up=acceptKey==null?"J":acceptKey.getTranslatedKeyMessage().getString();
            String down=declineKey==null?"K":declineKey.getTranslatedKeyMessage().getString();
            details=up+tr(" Ответить · "," Accept · ")+down+tr(" Отклонить"," Decline");
        }else if(active){
            text=call.name+(call.camera?tr(" · Камера в эфире"," · Camera live"):tr(" · Звонок"," · Call"));
            boolean speaker=call.speaker||call.remoteSpeaker;
            tint=call.camera||speaker?0xffff7679:0xff6decab;
            if(speaker)details=tr("Громкая связь: слышно рядом","Speaker: audible nearby");
        }
        var f=mc().font;int max=Math.max(51,g.guiWidth()-36);
        int width=Math.min(max,Math.max(f.width(text),f.width(details))+24);
        int x=g.guiWidth()-width-9,y=9,h=details.isEmpty()?23:35;
        g.fill(x,y,x+width,y+h,0xe0172339);g.fill(x,y,x+3,y+h,tint);
        g.drawString(f,f.plainSubstrByWidth(text,width-19),x+9,y+7,0xffeef5ff,false);
        if(!details.isEmpty())g.drawString(f,f.plainSubstrByWidth(details,width-19),x+9,y+20,0xffc6d7f4,false);
    }
    static String tr(String ru, String en) { return mc().getLanguageManager().getSelected().equals("ru_ru") ? ru : en; }
    static void send(String op) { send(op,o -> {}); }
    static void send(String op, Consumer<JsonObject> extra) {
        var o=PhoneWire.packet(op); extra.accept(o);
        try{sender.accept(PhoneWire.encode(o));}
        catch(IllegalArgumentException large){ notice(tr("Пакет не помещается","Phone data exceeds its limit")); }
    }
    private static JsonArray array(JsonObject o,String key) {
        var v=o.get(key); return v!=null&&v.isJsonArray()?v.getAsJsonArray():new JsonArray();
    }
    private static String str(JsonObject o,String key,int cap) {
        var v=o.get(key);
        if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString())return "";
        String s=v.getAsString(); return s.length()>cap?"":s;
    }
    private static UUID uuid(JsonObject o,String key) {
        try { return UUID.fromString(str(o,key,36)); } catch (RuntimeException invalid) { return null; }
    }
    private static boolean flag(JsonObject o,String key) {
        var v=o.get(key); return v!=null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean() && v.getAsBoolean();
    }
}
