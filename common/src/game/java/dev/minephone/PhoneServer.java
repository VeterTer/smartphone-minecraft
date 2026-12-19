package dev.minephone;

import dev.minephone.voice.PhoneVoice;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.Properties;

/** Minecraft server-side adapter. Loader entry points enqueue all callbacks on the server thread. */
public final class PhoneServer {
    private static final Map<MinecraftServer,PhoneHub> HUBS=new HashMap<>();
    private static BiConsumer<ServerPlayer,byte[]> sender=(player,payload)->{};
    private PhoneServer(){}
    public static void setSender(BiConsumer<ServerPlayer,byte[]> transport){sender=transport;}

    public static void receive(ServerPlayer player,byte[] payload){
        MinecraftServer server=player.getServer();
        if(server==null||server.getPlayerList().getPlayer(player.getUUID())!=player)return;
        HUBS.computeIfAbsent(server,PhoneServer::hub).receive(player.getUUID(),payload);
    }
    public static void start(MinecraftServer server){HUBS.computeIfAbsent(server,PhoneServer::hub);}
    public static void join(ServerPlayer player){
        if(player.getServer()!=null)HUBS.computeIfAbsent(player.getServer(),PhoneServer::hub).join(player.getUUID());
    }
    public static void leave(ServerPlayer player){
        PhoneHub hub=HUBS.get(player.getServer());
        if(hub!=null)hub.leave(player.getUUID());
    }
    public static void tick(MinecraftServer server){
        PhoneHub hub=HUBS.get(server);
        if(hub!=null&&server.getTickCount()%5==0)hub.tick();
    }
    public static void stop(MinecraftServer server){
        PhoneHub hub=HUBS.remove(server);
        if(hub!=null)hub.stop();
    }
    private static PhoneHub hub(MinecraftServer server){
        Path world=server.getWorldPath(LevelResource.ROOT);
        Path path=world.resolve("smartphone");
        PhoneVoice.configure(world);
        boolean video=videoEnabled(path);
        return new PhoneHub(new PhoneHub.Host(){
            public boolean videoAllowed(){return video;}
            public String name(UUID id){
                ServerPlayer p=server.getPlayerList().getPlayer(id);
                return p==null?null:p.getGameProfile().getName();
            }
            public boolean voiceReady(UUID id){return PhoneVoice.ready(id);}
            public boolean startVoice(UUID a,UUID b){return PhoneVoice.begin(a,b);}
            public void endVoice(UUID p){PhoneVoice.end(p);}
            public void mute(UUID p,boolean enabled){PhoneVoice.setMuted(p,enabled);}
            public void speaker(UUID p,boolean enabled){PhoneVoice.setSpeaker(p,enabled);}
            public void send(UUID p,byte[] bytes){
                ServerPlayer player=server.getPlayerList().getPlayer(p);
                if(player!=null)sender.accept(player,bytes);
            }
        },System::currentTimeMillis,path);
    }
    private static boolean videoEnabled(Path dir){
        Path file=dir.resolve("server.properties");
        try {
            Files.createDirectories(dir);
            if(Files.notExists(file))Files.writeString(file,"# Disable camera traffic for the entire world/server. Restart to apply.\nvideo_enabled=true\n", StandardCharsets.UTF_8);
            var properties=new Properties();
            try(var reader=Files.newBufferedReader(file,StandardCharsets.UTF_8)){properties.load(reader);}
            return Boolean.parseBoolean(properties.getProperty("video_enabled","true"));
        }catch(IOException|IllegalArgumentException ex){return false;}
    }
}
