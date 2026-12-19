package dev.minephone;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;

/** A bounded, versioned, per-world store. This class owns no Minecraft or client objects. */
final class PhoneStorage implements AutoCloseable {
    static final int ACCOUNTS=1024, CONTACTS=64, RECENTS=32, THREADS=128, MESSAGES=24, PHOTOS=2;
    private static final int MAGIC=0x534d5048, VERSION=2, LEGACY_VERSION=1, MAX_BYTES=32*1024*1024;
    private static final Logger LOG=Logger.getLogger(PhoneStorage.class.getName());
    final Map<UUID,Account> accounts=new HashMap<>();
    final LinkedHashMap<Pair,ThreadData> threads=new LinkedHashMap<>(16,.75f,true);
    long sequence;
    private final Path file;
    private final ExecutorService executor;
    private Future<?> saving;
    private boolean dirty, failed;
    private volatile boolean writeError;

    static final class Account {
        String name;
        boolean allowMessages=true,allowCalls=true,readReceipts=true;
        final Map<UUID,Contact> contacts=new LinkedHashMap<>();
        final Deque<Recent> recent=new ArrayDeque<>();
        Account(String name){this.name=name;}
    }
    record Contact(String alias,boolean saved,boolean favorite,boolean blocked){}
    record Recent(UUID peer,String result,boolean outgoing,boolean video,long time){}
    record Pair(UUID a,UUID b){
        static Pair of(UUID a,UUID b){return a.compareTo(b)<0?new Pair(a,b):new Pair(b,a);}
        boolean has(UUID id){return a.equals(id)||b.equals(id);}
        UUID other(UUID id){return a.equals(id)?b:a;}
    }
    static final class ThreadData{
        final List<Message> messages=new ArrayList<>();
        long hideA,hideB;
        long hidden(Pair key,UUID viewer){return key.a.equals(viewer)?hideA:hideB;}
        void hide(Pair key,UUID viewer,long sequence){if(key.a.equals(viewer))hideA=sequence;else hideB=sequence;}
    }
    record Message(long id,UUID from,UUID to,String kind,String body,long time,long delivered,long read) {
        Message delivered(long now){return new Message(id,from,to,kind,body,time,now,read);}
        Message read(long now){return new Message(id,from,to,kind,body,time,delivered==0?now:delivered,now);}
        com.google.gson.JsonObject wire(String op,UUID viewer,boolean showRead) {
            var q=PhoneWire.packet(op);
            q.addProperty("id",Long.toString(id));q.addProperty("from",from.toString());q.addProperty("to",to.toString());
            q.addProperty("kind",kind);q.addProperty(kind.equals("photo")?"data":"text",body);
            q.addProperty("time",time);q.addProperty("delivered",delivered!=0);
            q.addProperty("read",read!=0&&(showRead||to.equals(viewer)));return q;
        }
    }

    PhoneStorage(Path directory){
        file=directory==null?null:directory.resolve("directory.bin");
        executor=file==null?null:Executors.newSingleThreadExecutor(job->{
            var worker=new java.lang.Thread(job,"smartphone-storage");worker.setDaemon(true);return worker;
        });
        if(file!=null&&Files.exists(file)) {
            try{load();}
            catch(IOException|RuntimeException corrupt){
                accounts.clear();threads.clear();sequence=0;failed=true;
                LOG.log(Level.WARNING,"SmartPhone per-world storage could not be read. Existing data was left untouched.",corrupt);
            }
        }
    }
    boolean available(){return !failed;}
    void changed(){dirty=true;}
    Account account(UUID id,String name){
        Account entry=accounts.get(id);
        if(entry!=null){
            if(!entry.name.equals(name)){entry.name=name;changed();}
            return entry;
        }
        if(accounts.size()>=ACCOUNTS)return null;
        entry=new Account(name);accounts.put(id,entry);changed();
        return entry;
    }
    void save(){
        if(executor==null||failed||saving!=null&&!saving.isDone())return;
        if(!dirty&&!writeError)return;
        dirty=false;var snapshot=snapshot();saving=executor.submit(()->write(snapshot));
    }
    public void close(){
        if(executor==null)return;
        try{
            if(saving!=null)saving.get();
            save();if(saving!=null)saving.get();
        }catch(InterruptedException interrupted){java.lang.Thread.currentThread().interrupt();}
        catch(ExecutionException failure){LOG.log(Level.WARNING,"SmartPhone storage worker failed.",failure);}
        finally{executor.shutdown();}
    }
    private record AccountEntry(UUID id,String name,boolean messages,boolean calls,boolean receipts,Map<UUID,Contact> contacts,List<Recent> recent){}
    private record ThreadEntry(Pair pair,long hideA,long hideB,List<Message> messages){}
    private record Snapshot(long seq,List<AccountEntry> accounts,List<ThreadEntry> threads){}
    private Snapshot snapshot(){
        var profiles=new ArrayList<AccountEntry>(accounts.size());var messages=new ArrayList<ThreadEntry>(threads.size());
        accounts.forEach((id,a)->profiles.add(new AccountEntry(id,a.name,a.allowMessages,a.allowCalls,a.readReceipts,
            new LinkedHashMap<>(a.contacts),List.copyOf(a.recent))));
        threads.forEach((key,t)->messages.add(new ThreadEntry(key,t.hideA,t.hideB,List.copyOf(t.messages))));
        return new Snapshot(sequence,profiles,messages);
    }
    private void write(Snapshot s){
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"directory-", ".pending");
            try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))){
                out.writeInt(MAGIC);out.writeInt(VERSION);out.writeLong(s.seq);
                out.writeInt(s.accounts.size());
                for(var a:s.accounts){
                    id(out,a.id);out.writeUTF(a.name);
                    out.writeBoolean(a.messages);out.writeBoolean(a.calls);out.writeBoolean(a.receipts);
                    out.writeInt(a.contacts.size());
                    for(var e:a.contacts.entrySet()){
                        id(out,e.getKey());var c=e.getValue();out.writeUTF(c.alias);
                        out.writeBoolean(c.saved);out.writeBoolean(c.favorite);out.writeBoolean(c.blocked);
                    }
                    out.writeInt(a.recent.size());
                    for(var r:a.recent){
                        id(out,r.peer);out.writeUTF(r.result);out.writeBoolean(r.outgoing);out.writeBoolean(r.video);out.writeLong(r.time);
                    }
                }
                out.writeInt(s.threads.size());
                for(var t:s.threads){
                    id(out,t.pair.a);id(out,t.pair.b);out.writeLong(t.hideA);out.writeLong(t.hideB);out.writeInt(t.messages.size());
                    for(var m:t.messages){
                        out.writeLong(m.id);id(out,m.from);id(out,m.to);out.writeBoolean(m.kind.equals("photo"));
                        byte[] body=m.body.getBytes(StandardCharsets.UTF_8);out.writeInt(body.length);out.write(body);
                        out.writeLong(m.time);out.writeLong(m.delivered);out.writeLong(m.read);
                    }
                }
            }
            if(Files.size(temp)>MAX_BYTES)throw new IOException("Phone data size limit exceeded");
            try{Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException noAtomic){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
            writeError=false;
        }catch(IOException|RuntimeException error){
            if(!writeError)LOG.log(Level.WARNING,"SmartPhone could not save its per-world data.",error);writeError=true;
        }finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(IOException ignored){}}
    }
    private void load()throws IOException{
        if(Files.size(file)>MAX_BYTES)throw new IOException("Phone data size limit exceeded");
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))){
            if(in.readInt()!=MAGIC)throw new IOException("Unsupported phone data format");
            int version=in.readInt();
            if(version!=VERSION&&version!=LEGACY_VERSION)throw new IOException("Unsupported phone data format");
            sequence=in.readLong();if(sequence<0||sequence==Long.MAX_VALUE)throw new IOException("Invalid sequence");
            int count=count(in,ACCOUNTS);
            for(int i=0;i<count;i++){
                UUID key=id(in);String name=wellSized(in.readUTF(),64);
                if(version==LEGACY_VERSION)in.readUTF(); // Read and discard the retired seven-digit field.
                if(accounts.containsKey(key))throw new IOException("Duplicate player UUID");
                var a=new Account(name);
                a.allowMessages=in.readBoolean();a.allowCalls=in.readBoolean();a.readReceipts=in.readBoolean();
                int contacts=count(in,CONTACTS);
                for(int j=0;j<contacts;j++)a.contacts.put(id(in),new Contact(wellSized(in.readUTF(),48),in.readBoolean(),in.readBoolean(),in.readBoolean()));
                int recent=count(in,RECENTS);
                for(int j=0;j<recent;j++)a.recent.add(new Recent(id(in),wellSized(in.readUTF(),32),in.readBoolean(),in.readBoolean(),in.readLong()));
                accounts.put(key,a);
            }
            int total=count(in,THREADS);
            for(int i=0;i<total;i++){
                UUID a=id(in),b=id(in);
                if(a.compareTo(b)>=0||!accounts.containsKey(a)||!accounts.containsKey(b))throw new IOException("Invalid chat participants");
                var key=new Pair(a,b);if(threads.containsKey(key))throw new IOException("Duplicate chat");
                var t=new ThreadData();t.hideA=boundedSequence(in);t.hideB=boundedSequence(in);
                int messages=count(in,MESSAGES),photos=0;long last=0;
                for(int j=0;j<messages;j++){
                    long id=boundedSequence(in);UUID from=id(in),to=id(in);boolean photo=in.readBoolean();
                    if(id<=last||!key.has(from)||!key.other(from).equals(to)||photo&&++photos>PHOTOS)throw new IOException("Invalid message");
                    int size=count(in,photo?4*((PhoneWire.MAX_PHOTO+2)/3):PhoneWire.MAX_TEXT*4);
                    byte[] body=in.readNBytes(size);if(body.length!=size)throw new EOFException();
                    String data=new String(body,StandardCharsets.UTF_8);
                    if(data.isEmpty()||photo&&!PhoneWire.jpeg(data,false)||!photo&&!PhoneWire.message(data).equals(data))throw new IOException("Invalid message body");
                    t.messages.add(new Message(id,from,to,photo?"photo":"text",data,in.readLong(),in.readLong(),in.readLong()));
                    last=id;
                }
                threads.put(key,t);
            }
            if(in.read()!=-1)throw new IOException("Trailing data");
        }
    }
    private long boundedSequence(DataInputStream in)throws IOException{
        long value=in.readLong();if(value<0||value>sequence)throw new IOException("Invalid message counter");return value;
    }
    private static String wellSized(String s,int max)throws IOException{if(s.length()>max)throw new IOException("Invalid field");return s;}
    private static int count(DataInputStream in,int max)throws IOException{
        int n=in.readInt();if(n<0||n>max)throw new IOException("Invalid record count");return n;
    }
    private static void id(DataOutputStream out,UUID v)throws IOException{out.writeLong(v.getMostSignificantBits());out.writeLong(v.getLeastSignificantBits());}
    private static UUID id(DataInputStream in)throws IOException{return new UUID(in.readLong(),in.readLong());}
}
