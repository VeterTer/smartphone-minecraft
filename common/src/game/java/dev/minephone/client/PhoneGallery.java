package dev.minephone.client;

import dev.minephone.PhoneWire;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

/** Private gallery; the client accepts no filesystem paths from packets or GUI. */
final class PhoneGallery {
    public record Entry(UUID id,long time,boolean favorite) {}
    private static final int LIMIT = 144;
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(24),r->{Thread t=new Thread(r,"SmartPhone gallery");t.setDaemon(true);return t;},
            new ThreadPoolExecutor.AbortPolicy());
    private static Path folder;
    private static int epoch;
    private static final ArrayList<Entry> entries = new ArrayList<>();
    private static final LinkedHashMap<UUID,String> cache = new LinkedHashMap<>(16,.75f,true);
    private static final Set<UUID> loading = new HashSet<>();
    private static final String JPEG=".jpg";
    private PhoneGallery() {}

    private static Minecraft mc(){return Minecraft.getInstance();}
    private static Path worldFolder(){
        var mc=mc();
        if(mc.player==null||mc.level==null)return null;
        var single=mc.getSingleplayerServer(); var remote=mc.getCurrentServer();
        if(single==null&&remote==null)return null;
        String identity=single!=null ? "world:"+single.getWorldPath(LevelResource.ROOT).normalize().getFileName()
                : "server:"+remote.ip.strip().toLowerCase(Locale.ROOT);
        UUID world=UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return mc.gameDirectory.toPath().resolve("smartphone/gallery").resolve(world.toString())
                .resolve(mc.player.getUUID().toString());
    }
    private static void update(){
        Path here=worldFolder();
        if(Objects.equals(here,folder))return;
        reset();
        folder=here;
        if(here==null)return;
        int session=epoch;
        submit(()->{
            var list=new ArrayList<Entry>();
            try (var files=Files.newDirectoryStream(here,"*.jpg")){
                for(Path f:files){
                    if(list.size()>=LIMIT)break;
                    try{
                        if(!Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS)||Files.size(f)>PhoneWire.MAX_PHOTO)continue;
                        String name=f.getFileName().toString();
                        UUID id=UUID.fromString(name.substring(0,name.length()-JPEG.length()));
                        list.add(new Entry(id,Files.getLastModifiedTime(f,LinkOption.NOFOLLOW_LINKS).toMillis(),Files.isRegularFile(star(here,id),LinkOption.NOFOLLOW_LINKS)));
                    }catch(RuntimeException|IOException ignored){}
                }
            }catch(IOException ignored){}
            mc().execute(()->{if(session==epoch)for(var entry:list)if(entries.stream().noneMatch(e->e.id.equals(entry.id)))entries.add(entry);});
        });
    }
    static void reset(){epoch++;folder=null;entries.clear();cache.clear();loading.clear();}
    static List<Entry> recent(){update();return entries.stream().sorted(Comparator.comparingLong(Entry::time).reversed()).toList();}
    static int count(){return recent().size();}
    static void save(String data){
        update(); Path path=folder; int session=epoch;
        if(path==null||data==null||!PhoneWire.jpeg(data,false)||cache.containsValue(data))return;
        if(entries.size()>=LIMIT){
            PhoneClient.notice(PhoneClient.tr("В галерее нет места", "Gallery is full"));return;
        }
        var e=new Entry(UUID.randomUUID(),System.currentTimeMillis(),false);
        entries.add(e);remember(e.id,data);
        if(!submit(()->{
            try{
                Files.createDirectories(path);
                if(Files.isSymbolicLink(path))throw new IOException("Gallery is a link");
                try(var files=Files.newDirectoryStream(path,"*.jpg")){
                    int n=0;for(var ignored:files)if(++n>=LIMIT)throw new IOException("Gallery full");
                }
                Files.write(file(path,e.id),Base64.getDecoder().decode(data),StandardOpenOption.CREATE_NEW);
            }catch(IOException | RuntimeException ex){
                mc().execute(()->{if(session==epoch){entries.remove(e);cache.remove(e.id);failure();}});
            }
        })){entries.remove(e);cache.remove(e.id);failure();}
    }
    static String get(Entry e){
        update();Path path=folder; int session=epoch;
        if(path==null||e==null||entries.stream().noneMatch(x->x.id.equals(e.id)))return "";
        String v=cache.get(e.id); if(v!=null)return v;
        if(!loading.add(e.id))return "";
        if(!submit(()->{
            String result="";
            try{
                Path f=file(path,e.id);
                if(Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS)){
                    try(var in=Files.newInputStream(f,LinkOption.NOFOLLOW_LINKS)){
                        byte[] bytes=in.readNBytes(PhoneWire.MAX_PHOTO+1);
                        if(bytes.length<=PhoneWire.MAX_PHOTO){
                            String candidate=Base64.getEncoder().encodeToString(bytes);
                            if(PhoneWire.jpeg(candidate,false))result=candidate;
                        }
                    }
                }
            }catch(IOException ignored){}
            final String read=result;
            mc().execute(()->{if(session==epoch){loading.remove(e.id);remember(e.id,read);}});
        }))loading.remove(e.id);
        return "";
    }
    static void delete(Entry e){mutate(e,true);}
    static void favorite(Entry e){mutate(e,false);}
    private static void mutate(Entry e,boolean remove){
        update();Path path=folder;int session=epoch;
        if(path==null||e==null||!entries.contains(e))return;
        if(!submit(()->{
            try{
                if(remove){Files.deleteIfExists(file(path,e.id));Files.deleteIfExists(star(path,e.id));}
                else if(e.favorite)Files.deleteIfExists(star(path,e.id));
                else Files.write(star(path,e.id),new byte[0],StandardOpenOption.CREATE_NEW);
                mc().execute(()->{
                    if(session!=epoch)return;
                    entries.remove(e);
                    if(remove)cache.remove(e.id);else entries.add(new Entry(e.id,e.time,!e.favorite));
                });
            }catch(IOException ex){mc().execute(()->{if(session==epoch)failure();});}
        }))failure();
    }
    private static Path file(Path path,UUID id){return path.resolve(id+JPEG);}
    private static Path star(Path path,UUID id){return path.resolve(id+".star");}
    private static void remember(UUID id,String value){
        cache.put(id,value);
        while(cache.size()>16)cache.remove(cache.keySet().iterator().next());
    }
    private static boolean submit(Runnable action){
        try{IO.execute(action);return true;}catch(java.util.concurrent.RejectedExecutionException ignored){return false;}
    }
    private static void failure(){PhoneClient.notice(PhoneClient.tr("Не удалось сохранить изменения галереи","Could not save gallery changes"));}
}
