package dev.minephone;

import com.google.gson.*;
import java.nio.file.Path;
import java.util.*;
import static dev.minephone.PhoneStorage.*;
import java.util.function.LongSupplier;

/** Server-owned mail and call state; only the authenticated Minecraft connection can act as its player. */
public final class PhoneHub {
    public interface Host {
        String name(UUID player);
        default boolean videoAllowed(){return true;}
        boolean voiceReady(UUID player);
        boolean startVoice(UUID a,UUID b);
        void endVoice(UUID player);
        void mute(UUID player,boolean enabled);
        void speaker(UUID player,boolean enabled);
        void send(UUID recipient,byte[] payload);
    }
    private static final int MAX_ONLINE=128, MAX_ROWS=128;
    private static final long RING=30_000, QUOTA=1000;
    private final Host host;
    private final LongSupplier clock;
    private final PhoneStorage disk;
    private final Map<UUID,Participant> players=new HashMap<>();
    private final Set<UUID> present=new HashSet<>();
    private final Map<UUID,Boolean> voiceStatus=new HashMap<>();
    private final Map<UUID,Call> calls=new HashMap<>();
    private long nextSave,nextVoiceCheck;
    private final VideoQuota worldVideo = new VideoQuota(600, 12_000_000, 48, 1_200_000);

    private static final class Participant {
        boolean open;
        long window,nextMessage,nextCall,nextLookup,nextTyping,nextList;
        int used;
        final LinkedHashMap<UUID,Long> photoAcks=new LinkedHashMap<>();
        final VideoQuota video = new VideoQuota(VideoProfile.MAX_FPS, VideoProfile.WIRE_BYTES_PER_SECOND, 8, 400_000);
    }
    private static final class Side {boolean muted,speaker,camera;}
    private static final class Call {
        final UUID id=UUID.randomUUID(),from,to; boolean video,everVideo; final long timeout;
        final Side caller=new Side(), callee=new Side();
        boolean active; long started; UUID videoRequester;
        Call(UUID a,UUID b,boolean video,long now){from=a;to=b;this.video=video;this.everVideo=video;timeout=now+RING;}
        UUID other(UUID id){return from.equals(id)?to:from;}
        Side side(UUID id){return from.equals(id)?caller:callee;}
    }
    public PhoneHub(Host host,LongSupplier clock){this(host,clock,null);}
    public PhoneHub(Host host,LongSupplier clock,Path storageDirectory){
        this.host=Objects.requireNonNull(host);this.clock=Objects.requireNonNull(clock);this.disk=new PhoneStorage(storageDirectory);
    }

    /** Record an authenticated Minecraft join, without sending any packets before hello. */
    public void join(UUID actor){
        if(actor==null||!disk.available())return;
        String name=host.name(actor);
        if(name==null)return;
        disk.account(actor,name);
        if(present.add(actor))players.keySet().forEach(this::contactList);
    }

    public void receive(UUID actor,byte[] payload){
        if(actor==null||host.name(actor)==null)return;
        var in=PhoneWire.decode(payload);
        if(in==null)return;
        long now=clock.getAsLong();String op=PhoneWire.text(in,"op");
        if("hello".equals(op)){
            if(!players.containsKey(actor)){
                if(players.size()>=MAX_ONLINE)return;
                players.put(actor,new Participant());
                if(!disk.available()||disk.account(actor,host.name(actor))==null){
                    error(actor,"Хранилище телефона недоступно.");players.remove(actor);return;
                }
                present.add(actor);
                voiceStatus.put(actor,host.voiceReady(actor));
                deliverOffline(actor,now);
                players.keySet().forEach(this::contactList);
                for(var p:players.entrySet())if(p.getValue().open&&!actor.equals(p.getKey()))
                    send(actor,pose(p.getKey(),true));
            } else if(take(players.get(actor),now))contactList(actor);
            return;
        }
        Participant p=players.get(actor);if(p==null||(!"frame".equals(op)&&!take(p,now)))return;
        UUID peer=PhoneWire.uuid(in,"peer");
        switch(op){
            case "contacts"->{if(now>=p.nextList){p.nextList=now+500;contactList(actor);}}
            case "lookup"->{if(now>=p.nextLookup){p.nextLookup=now+500;lookup(actor,PhoneWire.nickname(PhoneWire.text(in,"nickname")));}}
            case "contact"->contactChange(actor,peer,in);
            case "prefs","settings"->settings(actor,in);
            case "recents"->recents(actor);
            case "pose"->{
                boolean state=PhoneWire.flag(in,"open");
                if(state!=p.open){p.open=state;var packet=pose(actor,state);players.keySet().forEach(id->send(id,packet));}
            }
            case "history"->history(actor,peer);
            case "read"->read(actor,peer,now);
            case "typing"->typing(actor,peer,PhoneWire.flag(in,"enabled"),p,now);
            case "delete_history"->deleteHistory(actor,peer);
            case "text","photo"->message(actor,peer,op,in,p,now);
            case "call"->invite(actor,peer,PhoneWire.flag(in,"video"),p,now);
            case "accept","end","reject","mute","speaker","camera","frame",
                 "video_request","video_accept","video_decline","video_off"->control(actor,op,in,p,now);
            default->{}
        }
    }

    private static boolean take(Participant p,long now){
        if(now-p.window>=QUOTA||now<p.window){p.window=now;p.used=0;}
        return ++p.used<=32;
    }
    private boolean reachable(UUID id){return id!=null&&players.containsKey(id)&&host.name(id)!=null;}
    private boolean blocked(UUID from,UUID to){
        var a=disk.accounts.get(from).contacts.get(to);var b=disk.accounts.get(to).contacts.get(from);
        return a!=null&&a.blocked()||b!=null&&b.blocked();
    }
    private boolean known(UUID actor,UUID peer){return peer!=null&&!peer.equals(actor)&&disk.accounts.containsKey(peer);}
    private JsonObject contactRow(UUID actor,UUID contact,int unread){
        var a=disk.accounts.get(contact);var own=disk.accounts.get(actor).contacts.get(contact);
        var row=new JsonObject();row.addProperty("id",contact.toString());
        String liveName=present.contains(contact)?host.name(contact):null;
        row.addProperty("name",liveName!=null?liveName:a.name);
        // Keep beta.4's online flag meaning "phone handshake complete"; newer clients use present for the server roster.
        row.addProperty("present",liveName!=null);
        row.addProperty("online",reachable(contact));row.addProperty("voice",reachable(contact)&&host.voiceReady(contact));
        row.addProperty("saved",own!=null&&own.saved());row.addProperty("alias",own==null?"":own.alias());
        row.addProperty("favorite",own!=null&&own.favorite());row.addProperty("blocked",own!=null&&own.blocked());
        row.addProperty("unread",unread);return row;
    }
    private Map<UUID,Integer> unread(UUID actor){
        var counts=new HashMap<UUID,Integer>();
        for(var e:disk.threads.entrySet()){
            var id=e.getKey();var t=e.getValue();
            if(id.has(actor)&&t.messages.stream().anyMatch(m->m.id()>t.hidden(id,actor)))
                counts.put(id.other(actor),(int)t.messages.stream().filter(m->m.to().equals(actor)&&m.read()==0&&m.id()>t.hidden(id,actor)).count());
        }
        return counts;
    }
    private void contactList(UUID actor){
        var account=disk.accounts.get(actor);if(account==null)return;
        var q=PhoneWire.packet("contacts");var list=new JsonArray();
        var mentions=unread(actor);
        var candidates=new HashSet<>(account.contacts.keySet());candidates.addAll(mentions.keySet());
        candidates.remove(actor);
        var live=present.stream().filter(id->!id.equals(actor)&&host.name(id)!=null)
                .sorted(Comparator.comparing(host::name,String.CASE_INSENSITIVE_ORDER).thenComparing(UUID::compareTo)).limit(MAX_ROWS).toList();
        live.forEach(id->list.add(contactRow(actor,id,mentions.getOrDefault(id,0))));
        candidates.removeAll(present);
        candidates.stream().filter(disk.accounts::containsKey)
            .sorted(Comparator.<UUID>comparingInt(id->{
                var state=account.contacts.get(id);
                if(state!=null&&state.favorite())return 0;
                if(mentions.getOrDefault(id,0)>0)return 1;
                if(state!=null)return 2;
                if(mentions.containsKey(id))return 3;
                return 4;
            }).thenComparing(id->disk.accounts.get(id).name,String.CASE_INSENSITIVE_ORDER).thenComparing(UUID::compareTo))
            .limit(MAX_ROWS).forEach(id->list.add(contactRow(actor,id,mentions.getOrDefault(id,0))));
        q.addProperty("voiceAvailable",host.voiceReady(actor));q.add("players",list);
        q.addProperty("allowMessages",account.allowMessages);q.addProperty("allowCalls",account.allowCalls);
        q.addProperty("readReceipts",account.readReceipts);send(actor,q);
    }
    private void lookup(UUID actor,String nickname){
        var q=PhoneWire.packet("lookup");q.addProperty("nickname",nickname);
        UUID peer=findNickname(nickname);
        q.add("contact",known(actor,peer)?contactRow(actor,peer,unread(actor).getOrDefault(peer,0)):JsonNull.INSTANCE);send(actor,q);
    }
    private UUID findNickname(String nickname){
        if(nickname.isEmpty())return null;
        UUID online=null, offline=null;
        boolean offlineAmbiguous=false;
        for(var e:disk.accounts.entrySet()){
            if(!e.getValue().name.equalsIgnoreCase(nickname))continue;
            UUID id=e.getKey();
            String live=present.contains(id)?host.name(id):null;
            if(live!=null&&live.equalsIgnoreCase(nickname)){
                if(online!=null)return null;
                online=id;
            }else if(offline!=null)offlineAmbiguous=true;
            else offline=id;
        }
        // Do not guess which historic account owns a reused nickname.
        return online!=null?online:offlineAmbiguous?null:offline;
    }
    private void contactChange(UUID actor,UUID peer,JsonObject in){
        if(!known(actor,peer))return;
        var contacts=disk.accounts.get(actor).contacts;
        Contact previous=contacts.getOrDefault(peer,new Contact("",false,false,false));
        Contact next;
        switch(PhoneWire.text(in,"action")){
            case "save"->next=new Contact(previous.alias(),true,previous.favorite(),previous.blocked());
            case "remove"->next=new Contact("",false,false,previous.blocked());
            case "rename"->{
                String alias=PhoneWire.message(PhoneWire.text(in,"alias"));
                if(alias.length()>48)return;
                next=new Contact(alias,true,previous.favorite(),previous.blocked());
            }
            case "favorite"->next=new Contact(previous.alias(),true,PhoneWire.flag(in,"enabled"),previous.blocked());
            case "block"->next=new Contact(previous.alias(),previous.saved(),previous.favorite(),PhoneWire.flag(in,"enabled"));
            default->{return;}
        }
        if(next.saved()||next.blocked()){
            if(!contacts.containsKey(peer)&&contacts.size()>=CONTACTS){error(actor,"Слишком много контактов.");return;}
            contacts.put(peer,next);
        }else contacts.remove(peer);
        if(next.blocked()&&calls.containsKey(actor)&&calls.get(actor).other(actor).equals(peer))
            end(calls.get(actor),"Вызов завершён.","ended");
        disk.changed();contactList(actor);
    }
    private void settings(UUID actor,JsonObject in){
        var a=disk.accounts.get(actor);
        a.allowMessages=preference(in,"allowMessages",a.allowMessages);
        a.allowCalls=preference(in,"allowCalls",a.allowCalls);
        a.readReceipts=preference(in,"readReceipts",a.readReceipts);
        disk.changed();contactList(actor);
    }
    private static boolean preference(JsonObject in,String key,boolean old){
        var v=in.get(key);return v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isBoolean()?v.getAsBoolean():old;
    }
    private JsonObject pose(UUID p,boolean open){
        var q=PhoneWire.packet("pose");q.addProperty("player",p.toString());q.addProperty("open",open);return q;
    }
    private void message(UUID from,UUID to,String kind,JsonObject in,Participant state,long now){
        boolean photo=kind.equals("photo");
        UUID transfer=photo?PhoneWire.uuid(in,"transfer"):null;
        if(transfer!=null&&state.photoAcks.containsKey(transfer)){photoAck(from,transfer,state.photoAcks.get(transfer),"");return;}
        if(state.nextMessage>now){if(transfer!=null)photoAck(from,transfer,0,"rate_limit");return;}
        state.nextMessage=now+(photo?2000:400);
        if(!known(from,to)||blocked(from,to)||!disk.accounts.get(to).allowMessages){
            if(transfer!=null)photoAck(from,transfer,0,"message_forbidden");else error(from,"Нельзя отправить сообщение этому игроку.");
            return;
        }
        String body=photo?PhoneWire.text(in,"data"):PhoneWire.message(PhoneWire.text(in,"text"));
        if(body.isEmpty()||photo&&!PhoneWire.jpeg(body,false)){
            if(transfer!=null)photoAck(from,transfer,0,"message_invalid");else error(from,"Не удалось отправить пустое или слишком большое сообщение.");
            return;
        }
        var key=Pair.of(from,to);
        var thread=disk.threads.computeIfAbsent(key,k->new ThreadData());
        if(kind.equals("photo")&&thread.messages.stream().filter(m->m.kind().equals("photo")).count()>=PHOTOS){
            for(var it=thread.messages.iterator();it.hasNext();)if(it.next().kind().equals("photo")){it.remove();break;}
        }
        var msg=new Message(++disk.sequence,from,to,kind,body,now,reachable(to)?Math.max(1,now):0,0);thread.messages.add(msg);
        while(thread.messages.size()>MESSAGES)thread.messages.remove(0);
        while(disk.threads.size()>THREADS)disk.threads.remove(disk.threads.keySet().iterator().next());
        disk.changed();
        send(from,msg.wire("message",from,false));send(to,msg.wire("message",to,false));
        if(transfer!=null){
            state.photoAcks.put(transfer,msg.id());
            if(state.photoAcks.size()>24)state.photoAcks.remove(state.photoAcks.keySet().iterator().next());
            photoAck(from,transfer,msg.id(),"");
        }
        contactList(from);if(reachable(to))contactList(to);
    }
    private void photoAck(UUID from,UUID transfer,long storedId,String error){
        var q=PhoneWire.packet("photo_ack");q.addProperty("transfer",transfer.toString());
        q.addProperty("id",Long.toString(storedId));q.addProperty("accepted",storedId>0);
        if(!error.isEmpty())q.addProperty("code",error);
        send(from,q);
    }
    private void history(UUID actor,UUID peer){
        if(peer==null||peer.equals(actor))return;
        var q=PhoneWire.packet("history");q.addProperty("peer",peer.toString());var a=new JsonArray();
        var key=Pair.of(actor,peer);var thread=disk.threads.get(key);var dest=disk.accounts.get(peer);
        if(thread!=null)for(Message m:thread.messages)if(m.id()>thread.hidden(key,actor))a.add(m.wire("message",actor,dest!=null&&dest.readReceipts));
        q.add("messages",a);send(actor,q);
    }
    private void typing(UUID actor,UUID peer,boolean enabled,Participant p,long now){
        if(!known(actor,peer)||!reachable(peer)||blocked(actor,peer)||!disk.accounts.get(peer).allowMessages||now<p.nextTyping)return;
        p.nextTyping=now+500;
        var q=PhoneWire.packet("typing");q.addProperty("from",actor.toString());q.addProperty("enabled",enabled);send(peer,q);
    }
    private void deleteHistory(UUID actor,UUID peer){
        if(!known(actor,peer))return;
        var key=Pair.of(actor,peer);var thread=disk.threads.get(key);
        if(thread!=null){thread.hide(key,actor,disk.sequence);disk.changed();}
        history(actor,peer);contactList(actor);
    }
    private void sendReceipt(Message message,boolean canShowRead){
        var q=PhoneWire.packet("receipt");q.addProperty("id",Long.toString(message.id()));
        q.addProperty("peer",message.to().toString());
        q.addProperty("delivered",message.delivered()>0);q.addProperty("read",canShowRead&&message.read()>0);
        send(message.from(),q);
    }
    private void read(UUID actor,UUID peer,long now){
        if(!known(actor,peer))return;
        var key=Pair.of(actor,peer);var thread=disk.threads.get(key);if(thread==null)return;
        boolean changed=false;
        for(int i=0;i<thread.messages.size();i++){
            var m=thread.messages.get(i);
            if(!m.to().equals(actor)||m.read()!=0||m.id()<=thread.hidden(key,actor))continue;
            var read=m.read(Math.max(1,now));thread.messages.set(i,read);changed=true;
            if(disk.accounts.get(actor).readReceipts)sendReceipt(read,true);
        }
        if(changed){disk.changed();contactList(actor);}
    }
    private void deliverOffline(UUID actor,long now){
        int replay=0;
        for(var e:disk.threads.entrySet()){
            if(!e.getKey().has(actor))continue;
            var t=e.getValue();UUID peer=e.getKey().other(actor);
            if(blocked(peer,actor))continue;
            for(int i=0;i<t.messages.size();i++){
                var m=t.messages.get(i);
                if(!m.to().equals(actor)||m.delivered()>0||m.id()<=t.hidden(e.getKey(),actor))continue;
                var delivered=m.delivered(Math.max(1,now));t.messages.set(i,delivered);disk.changed();
                sendReceipt(delivered,false);
                // Directory still reports all unread messages; avoid saturating login with large media.
                if(replay<8&&delivered.kind().equals("text")){send(actor,delivered.wire("message",actor,false));replay++;}
            }
        }
    }
    private void recents(UUID actor){
        var q=PhoneWire.packet("recents");var rows=new JsonArray();
        for(var r:disk.accounts.get(actor).recent){
            var acct=disk.accounts.get(r.peer());if(acct==null)continue;
            var row=new JsonObject();row.addProperty("peer",r.peer().toString());
            row.addProperty("name",acct.name);
            row.addProperty("result",r.result());row.addProperty("outgoing",r.outgoing());
            row.addProperty("video",r.video());row.addProperty("time",r.time());rows.add(row);
        }
        q.add("calls",rows);send(actor,q);
    }
    private void recordCall(UUID actor,UUID peer,String result,boolean outgoing,boolean video,long time){
        var a=disk.accounts.get(actor);if(a==null||!known(actor,peer))return;
        a.recent.addFirst(new Recent(peer,result,outgoing,video,time));while(a.recent.size()>RECENTS)a.recent.removeLast();
        disk.changed();
    }
    private void invite(UUID from,UUID to,boolean video,Participant p,long now){
        if(now<p.nextCall)return;p.nextCall=now+2000;
        if(!known(from,to)||!reachable(to)||blocked(from,to)||!disk.accounts.get(to).allowCalls){
            recordCall(from,to,"unavailable",true,video,now);error(from,"Игрок сейчас недоступен.");return;
        }
        if(calls.containsKey(from)||calls.containsKey(to)){recordCall(from,to,"busy",true,video,now);error(from,"Линия занята.");return;}
        if(!host.voiceReady(from)||!host.voiceReady(to)){recordCall(from,to,"unavailable",true,video,now);error(from,"У обоих игроков должен быть подключён Simple Voice Chat.");return;}
        if(video&&!host.videoAllowed()){
            recordCall(from,to,"unavailable",true,true,now);error(from,"Видеозвонки отключены сервером.");return;
        }
        var c=new Call(from,to,video,now);calls.put(from,c);calls.put(to,c);update(c);
    }

    private void control(UUID actor,String op,JsonObject in,Participant state,long now){
        Call c=calls.get(actor);
        if(c==null||!c.id.equals(PhoneWire.uuid(in,"id")))return;
        UUID peer=c.other(actor);
        if(!reachable(peer)){end(c,"Игрок отключился.",c.active?"ended":"unavailable");return;}
        boolean enabled=PhoneWire.flag(in,"enabled");
        Side s=c.side(actor);
        switch(op){
            case "accept"->{
                if(c.active||!actor.equals(c.to)||now>=c.timeout)return;
                if(c.video&&!host.videoAllowed()){end(c,"Видеозвонки отключены сервером.","unavailable");return;}
                if(!host.startVoice(c.from,c.to)){end(c,"Не удалось подключить голосовой чат.","unavailable");return;}
                c.active=true;c.started=now;update(c);
            }
            case "end"->end(c,"Вызов завершён.",!c.active&&actor.equals(c.to)?"rejected":"ended");
            case "reject"->{if(!c.active&&actor.equals(c.to))end(c,"Вызов отклонён.","rejected");}
            case "mute"->{if(c.active){s.muted=enabled;host.mute(actor,enabled);update(c);}}
            case "speaker"->{if(c.active){s.speaker=enabled;update(c);host.speaker(actor,enabled);}}
            case "camera"->{if(c.active&&c.video&&host.videoAllowed()){s.camera=enabled;update(c);}}
            case "video_request"->{if(c.active&&!c.video&&c.videoRequester==null){
                if(!host.videoAllowed()){error(actor,"Видеозвонки отключены сервером.");return;}
                c.videoRequester=actor;update(c);
            }}
            case "video_accept"->{if(c.active&&!c.video&&host.videoAllowed()&&peer.equals(c.videoRequester)){c.videoRequester=null;c.video=true;c.everVideo=true;update(c);}}
            case "video_decline"->{if(c.active&&c.videoRequester!=null){c.videoRequester=null;update(c);}}
            case "video_off"->{if(c.active&&c.video){
                c.video=false;c.caller.camera=false;c.callee.camera=false;c.videoRequester=null;update(c);
            }}
            case "frame"->{
                if(!c.active||!c.video||!host.videoAllowed()||!s.camera)return;
                String image=PhoneWire.text(in,"data");
                if(image.length()<32||image.length()>4*((PhoneWire.MAX_FRAME+2)/3)
                        ||!state.video.tryFrame(image.length(),now)||!worldVideo.tryFrame(image.length(),now)
                        ||!PhoneWire.jpeg(image,true))return;
                var q=PhoneWire.packet("frame");q.addProperty("id",c.id.toString());q.addProperty("data",image);
                send(peer,q);
            }
            default->{}
        }
    }
    private void callView(Call c,UUID to,String mode,String reason){
        UUID peer=c.other(to);Side side=c.side(to),remote=c.side(peer);var q=PhoneWire.packet("call");
        q.addProperty("id",c.id.toString());q.addProperty("peer",peer.toString());q.addProperty("name",Objects.toString(host.name(peer),"Player"));
        q.addProperty("mode",mode);q.addProperty("video",c.video);q.addProperty("mute",side.muted);
        q.addProperty("started",c.started);q.addProperty("videoRequest",to.equals(c.videoRequester));
        q.addProperty("remoteVideoRequest",peer.equals(c.videoRequester));
        q.addProperty("speaker",side.speaker);q.addProperty("camera",side.camera);
        q.addProperty("remoteCamera",remote.camera);q.addProperty("remoteSpeaker",remote.speaker);
        if(reason!=null){q.addProperty("reason",reason);q.addProperty("reasonCode",languageKey(reason));}
        send(to,q);
    }
    private void update(Call c){
        callView(c,c.from,c.active?"active":"outgoing",null);
        callView(c,c.to,c.active?"active":"ringing",null);
    }
    private void end(Call c,String reason,String result){
        calls.remove(c.from,c);calls.remove(c.to,c);
        if(c.active)host.endVoice(c.from);
        long now=clock.getAsLong();recordCall(c.from,c.to,result,true,c.everVideo,now);recordCall(c.to,c.from,result,false,c.everVideo,now);
        callView(c,c.from,"ended",reason);callView(c,c.to,"ended",reason);
    }
    public void tick(){
        long now=clock.getAsLong();
        if(now>=nextSave){nextSave=now+2_000;disk.save();}
        if(now>=nextVoiceCheck){
            nextVoiceCheck=now+1000;
            boolean changed=false;
            for(UUID id:players.keySet()){
                boolean ready=host.voiceReady(id);
                changed|=!Objects.equals(voiceStatus.put(id,ready),ready);
            }
            if(changed)players.keySet().forEach(this::contactList);
        }
        for(Call c:new HashSet<>(calls.values())){
            if(!reachable(c.from)||!reachable(c.to))end(c,"Игрок отключился.",c.active?"ended":"unavailable");
            else if(!c.active&&now>=c.timeout)end(c,"Нет ответа.","missed");
            else if(c.active&&(!host.voiceReady(c.from)||!host.voiceReady(c.to)))end(c,"Голосовое соединение потеряно.","ended");
            else if(c.active&&c.video&&!host.videoAllowed()){
                c.video=false;c.caller.camera=false;c.callee.camera=false;c.videoRequester=null;update(c);
            }
        }
    }
    public void leave(UUID who){
        var p=players.remove(who);
        boolean wasPresent=present.remove(who);
        voiceStatus.remove(who);
        if(p==null&&!wasPresent)return;
        Call c=calls.get(who);if(c!=null)end(c,"Игрок отключился.",c.active?"ended":"unavailable");
        for(UUID id:players.keySet()){
            if(p!=null&&p.open)send(id,pose(who,false));
            contactList(id);
        }
    }
    public void stop(){
        long now=clock.getAsLong();
        for(Call c:new HashSet<>(calls.values())){
            if(c.active)host.endVoice(c.from);
            String result=c.active?"ended":"unavailable";
            recordCall(c.from,c.to,result,true,c.everVideo,now);recordCall(c.to,c.from,result,false,c.everVideo,now);
        }
        calls.clear();players.clear();present.clear();voiceStatus.clear();disk.close();
    }
    private void send(UUID to,JsonObject packet){if(to!=null&&reachable(to))host.send(to,PhoneWire.encode(packet));}
    private void error(UUID to,String message){var q=PhoneWire.packet("error");q.addProperty("message",message);q.addProperty("code",languageKey(message));send(to,q);}
    private static String languageKey(String message){
        return switch(message){
            case "Хранилище телефона недоступно."->"storage_unavailable";
            case "Слишком много контактов."->"contact_limit";
            case "Вызов завершён."->"call_ended";
            case "Нельзя отправить сообщение этому игроку."->"message_forbidden";
            case "Не удалось отправить пустое или слишком большое сообщение."->"message_invalid";
            case "Игрок сейчас недоступен."->"player_unavailable";
            case "Линия занята."->"busy";
            case "У обоих игроков должен быть подключён Simple Voice Chat."->"voice_required";
            case "Видеозвонки отключены сервером."->"video_disabled";
            case "Игрок отключился."->"player_left";
            case "Не удалось подключить голосовой чат."->"voice_failed";
            case "Вызов отклонён."->"call_rejected";
            case "Нет ответа."->"no_answer";
            case "Голосовое соединение потеряно."->"voice_lost";
            default->"";
        };
    }
}
