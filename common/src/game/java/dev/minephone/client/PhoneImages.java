package dev.minephone.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.minephone.PhoneCameraGeometry;
import net.minecraft.client.renderer.GameRenderer;
import dev.minephone.PhoneWire;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** JPEG decoding is off the render thread; GPU uploads and frees stay on the Minecraft thread. */
final class PhoneImages {
    private static final int MAX_TEXTURES=16, MAX_PENDING=6;
    private static final long MAX_PIXELS=8_000_000;
    private static final ThreadPoolExecutor CODEC=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(14), task->{
                var t=new Thread(task,"SmartPhone image decoder");
                t.setDaemon(true);
                return t;
            });
    // Separate still images from real-time slots: a photo burst cannot fill the video queue.
    private static final ThreadPoolExecutor VIDEO_CODEC=new ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(4), task->{
                var t=new Thread(task,"SmartPhone call decoder");
                t.setDaemon(true);
                return t;
            });
    private static final int MAX_VIDEO_CHARS=4*((PhoneWire.MAX_FRAME+2)/3);
    private final Video remote=new Video();
    private static final class Video {
        String attempted="";
        Texture image;
        DynamicTexture texture;
        boolean decoding;
        int epoch;
    }

    private record Texture(ResourceLocation id,int width,int height) {
        long pixels(){return (long)width*height;}
    }
    private final LinkedHashMap<String,Texture> images=new LinkedHashMap<>(16,.75f,true);
    private final Set<String> pending=new HashSet<>();
    private final LinkedHashMap<String,Boolean> invalid=new LinkedHashMap<>(8,.75f,true);
    private long pixels;
    private boolean closed;

    boolean draw(GuiGraphics g,String data,int x,int y,int w,int h){
        Texture image=request(data);
        if(image==null||w<1||h<1)return false;
        blit(g,image,x,y,w,h);
        return true;
    }

    boolean thumbnail(GuiGraphics g,String data,int x,int y,int w,int h){
        Texture image=request(data);
        if(image==null||w<1||h<1)return false;
        cover(g,image,x,y,w,h);
        return true;
    }

    boolean zoom(GuiGraphics g,String data,int x,int y,int w,int h){
        Texture image=request(data);
        if(image==null||w<1||h<1)return false;
        double aspect=w/(double)h;
        int regionW=Math.max(1,(int)(Math.min(image.width(),image.height()*aspect)/2)),
                regionH=Math.max(1,(int)(Math.min(image.height(),image.width()/aspect)/2));
        g.blit(image.id(),x,y,w,h,(image.width()-regionW)/2f,(image.height()-regionH)/2f,
                regionW,regionH,image.width(),image.height());
        return true;
    }

    static boolean viewfinder(GuiGraphics g,int x,int y,int w,int h){
        return liveCover(g,PhoneMedia.viewfinder(),x,y,w,h,PhoneMedia.zoom(),PhoneMedia.front()&&PhoneSettings.get().mirror);
    }

    static boolean localVideo(GuiGraphics g,int x,int y,int w,int h){
        return liveCover(g,PhoneMedia.localVideo(),x,y,w,h,1,false);
    }

    /** The independent camera's color attachment already lives on the GPU: no CPU copy or codec. */
    private static boolean liveCover(GuiGraphics g,RenderTarget frame,int x,int y,int w,int h,double zoom,boolean mirror){
        if(frame==null||w<1||h<1||frame.getColorTextureId()<0)return false;
        var uv=PhoneCameraGeometry.previewCrop(frame.width,frame.height,w,h,zoom,mirror);
        g.flush();
        RenderSystem.setShaderTexture(0,frame.getColorTextureId());
        RenderSystem.setShaderColor(1,1,1,1);
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        var pose=g.pose().last().pose();
        var buffer=Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        buffer.vertex(pose,x,y,0).uv(uv.left(),uv.top()).endVertex();
        buffer.vertex(pose,x,y+h,0).uv(uv.left(),uv.bottom()).endVertex();
        buffer.vertex(pose,x+w,y+h,0).uv(uv.right(),uv.bottom()).endVertex();
        buffer.vertex(pose,x+w,y,0).uv(uv.right(),uv.top()).endVertex();
        BufferUploader.drawWithShader(buffer.end());
        return true;
    }

    /** One in-flight decode per feed. A busy feed picks up the newest input on the next draw. */
    boolean video(GuiGraphics g,String data,int x,int y,int w,int h){
        Video slot=remote;
        if(data==null||data.isBlank()){clearVideo(slot);return false;}
        if(w<1||h<1||closed)return false;
        if(!slot.decoding&&data.length()<=MAX_VIDEO_CHARS&&!data.equals(slot.attempted)){
            slot.decoding=true;
            slot.attempted=data;
            final int epoch=slot.epoch;
            try{
                VIDEO_CODEC.execute(()->{
                    NativeImage decoded=decode(data,true);
                    Minecraft.getInstance().execute(()->completeVideo(slot,epoch,decoded));
                });
            }catch(RejectedExecutionException overloaded){slot.decoding=false;slot.attempted="";}
        }
        if(slot.image==null)return false;
        cover(g,slot.image,x,y,w,h);
        return true;
    }

    private void completeVideo(Video slot,int epoch,NativeImage decoded){
        slot.decoding=false;
        if(decoded==null)return;
        if(closed||epoch!=slot.epoch){decoded.close();return;}
        int w=decoded.getWidth(),h=decoded.getHeight();
        if(slot.image!=null&&slot.image.width()==w&&slot.image.height()==h){
            boolean adopted=false;
            try{
                slot.texture.setPixels(decoded);
                adopted=true;
                slot.texture.upload();
                PhoneVideoDiagnostics.REMOTE.frame(w,h);
            }catch(RuntimeException ignored){
                if(!adopted)decoded.close();
                clearVideo(slot);
            }
            return;
        }
        if(slot.image!=null){release(slot.image);slot.image=null;slot.texture=null;}
        DynamicTexture uploaded=null;
        try{
            uploaded=new DynamicTexture(decoded);
            var id=Minecraft.getInstance().getTextureManager().register("smartphone_call",uploaded);
            slot.image=new Texture(id,w,h);
            slot.texture=uploaded;
            PhoneVideoDiagnostics.REMOTE.frame(w,h);
        }catch(RuntimeException failed){
            if(uploaded==null)decoded.close();else uploaded.close();
        }
    }

    private static NativeImage decode(String data,boolean video){
        try {
            byte[] bytes=PhoneWire.decodeJpeg(data,video);
            if(bytes!=null)return NativeImage.read(new ByteArrayInputStream(bytes));
        }catch(RuntimeException|java.io.IOException invalidData){
            // Malformed JPEG is dropped before scheduling any upload.
        }
        return null;
    }

    void clearVideos(){clearVideo(remote);}
    private static void clearVideo(Video slot){
        if(slot.attempted.isEmpty()&&slot.image==null)return;
        ++slot.epoch;slot.attempted="";
        if(slot.image!=null)release(slot.image);
        slot.image=null;slot.texture=null;
    }

    private Texture request(String data){
        if(closed||data==null||data.isBlank()||data.length()>4*((PhoneWire.MAX_PHOTO+2)/3))return null;
        Texture existing=images.get(data);
        if(existing!=null)return existing;
        if(invalid.containsKey(data)||!pending.contains(data)&&pending.size()>=MAX_PENDING)return null;
        if(!pending.add(data))return null;
        try{
            CODEC.execute(()->{
                NativeImage decoded=decode(data,false);
                Minecraft.getInstance().execute(()->complete(data,decoded));
            });
        }catch(RejectedExecutionException overloaded){pending.remove(data);}
        return null;
    }

    private void complete(String data,NativeImage decoded){
        pending.remove(data);
        if(decoded==null||closed){
            if(decoded!=null)decoded.close();
            else if(!closed){
                invalid.put(data,true);
                while(invalid.size()>8)invalid.remove(invalid.keySet().iterator().next());
            }
            return;
        }
        int width=decoded.getWidth(),height=decoded.getHeight();
        DynamicTexture uploaded=null;
        try{
            uploaded=new DynamicTexture(decoded);
            var id=Minecraft.getInstance().getTextureManager().register("smartphone_media",uploaded);
            var image=new Texture(id,width,height);
            images.put(data,image);pixels+=image.pixels();
            while(images.size()>MAX_TEXTURES||pixels>MAX_PIXELS){
                var oldest=images.entrySet().iterator().next();
                release(oldest.getValue());pixels-=oldest.getValue().pixels();images.remove(oldest.getKey());
            }
        }catch(RuntimeException failure){
            if(uploaded==null)decoded.close();else uploaded.close();
        }
    }

    private static void blit(GuiGraphics g,Texture image,int x,int y,int w,int h){
        float scale=Math.min((float)w/image.width(),(float)h/image.height());
        int sw=Math.max(1,Math.round(image.width()*scale)),sh=Math.max(1,Math.round(image.height()*scale));
        g.blit(image.id(),x+(w-sw)/2,y+(h-sh)/2,sw,sh,0f,0f,image.width(),image.height(),image.width(),image.height());
    }

    private static void cover(GuiGraphics g,Texture image,int x,int y,int w,int h){
        double aspect=w/(double)h;
        int rw=Math.max(1,(int)Math.min(image.width(),image.height()*aspect));
        int rh=Math.max(1,(int)Math.min(image.height(),image.width()/aspect));
        g.blit(image.id(),x,y,w,h,(image.width()-rw)/2f,(image.height()-rh)/2f,
                rw,rh,image.width(),image.height());
    }

    void clear(){
        closed=true;clearVideos();images.values().forEach(PhoneImages::release);
        images.clear();pending.clear();invalid.clear();pixels=0;
    }
    private static void release(Texture t){Minecraft.getInstance().getTextureManager().release(t.id());}
}
