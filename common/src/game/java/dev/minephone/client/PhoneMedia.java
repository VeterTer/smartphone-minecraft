package dev.minephone.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.minephone.PhoneCameraGeometry;
import dev.minephone.PhoneWire;
import dev.minephone.VideoProfile;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.ImageWriteParam;
import javax.imageio.IIOImage;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Render-thread GPU viewfinder plus bounded downscaled readback for photos and outgoing video. */
public final class PhoneMedia {
    private static final int[][] STILL={{384,216},{768,432},{1280,720}};
    private static final Executor CODEC=Executors.newSingleThreadExecutor(r->{
        var t=new Thread(r,"SmartPhone image encoder");t.setDaemon(true);return t;
    });
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    // Only the single encoder worker touches these caches.
    private static ImageWriter jpegWriter;
    private static BufferedImage codecRgb,codecScaled;
    private static final ByteArrayOutputStream CODEC_BYTES=new ByteArrayOutputStream(48_000);
    private static Consumer<String> video,photo;
    private static CameraType previous, applied;
    private static PhoneCameraGeometry.Surface observedSurface;
    private static long surfaceRevision, photoRequest;
    private static TextureTarget capture,camera,mainCopy;
    private static RenderTarget live;
    private static boolean inCameraPass,cameraFailed;
    private static Boolean externalRenderer;
    private static final org.slf4j.Logger LOGGER=com.mojang.logging.LogUtils.getLogger();
    private static long nextFrame,nextPreview,captureAfter;
    private static int generation, lensEpoch, selectedQuality=-1, pressure, recovery;
    private static long lastVideoCapture;
    private static VideoProfile profile=VideoProfile.BALANCED;
    private static boolean front = true, preview;
    private static double zoom=1;
    private PhoneMedia(){}

    static boolean front(){return front;}
    static void setFront(boolean enabled){
        if(front==enabled)return;
        front=enabled;lensEpoch++;nextFrame=0;nextPreview=0;lastVideoCapture=0;pressure=0;recovery=0;live=null;
        syncPerspective();
    }
    static double zoom(){return zoom;}
    static void setZoom(double value){
        double next=Double.isFinite(value)?Math.max(1,Math.min(4,value)):1;
        if (zoom==next)return;
        zoom=next;
    }
    static RenderTarget viewfinder(){return preview?live:null;}
    static RenderTarget localVideo(){return video!=null?live:null;}
    static void setPreview(boolean enabled,boolean selfie){
        if(preview!=enabled){nextPreview=0;if(!enabled&&video==null)live=null;}
        preview=enabled;if(enabled&&front!=selfie)setFront(selfie);
        syncPerspective();
    }
    static void requestPhoto(Consumer<String> ready){
        photoRequest++;photo=ready;captureAfter=System.nanoTime()+65_000_000L;syncPerspective();
    }
    static void cancelPhoto(){photoRequest++;photo=null;syncPerspective();}
    static void setVideo(Consumer<String> frames){
        if(frames!=video){
            if(frames!=null){selectedQuality=-1;selectProfile();}
            nextPreview=0;
            if(frames==null&&!preview)live=null;
        }
        video=frames;
        syncPerspective();
    }
    public static boolean inCameraPass(){return inCameraPass;}
    public static void setCameraPass(boolean value){
        inCameraPass=value;
    }
    public static boolean wantsSelfie(){return front;}
    public static boolean isSelfiePass(){return inCameraPass&&front;}
    public static boolean compatibilitySelfie(){return applied==CameraType.THIRD_PERSON_FRONT&&!inCameraPass;}
    /** Reapply a lens before the game decides which world perspective to render. */
    public static void beforeWorld(){
        if(!inCameraPass&&(preview||video!=null||photo!=null||BUSY.get())){
            observeSurface();
            syncPerspective();
        }
    }
    /** Native resize events also invalidate work when GL reuses a framebuffer name. */
    public static void framebufferResized(){
        surfaceRevision++;
        if(preview||video!=null||photo!=null||BUSY.get())invalidateSurfaceFrames();
    }
    private static PhoneCameraGeometry.Surface mainSurface(){
        Minecraft mc=Minecraft.getInstance();
        RenderTarget target=mc.getMainRenderTarget();
        return new PhoneCameraGeometry.Surface(target,target.frameBufferId,target.width,target.height,
                mc.getWindow().isFullscreen(),surfaceRevision);
    }
    private static void observeSurface(){
        var surface=mainSurface();
        if(observedSurface!=null&&!observedSurface.matches(surface))invalidateSurfaceFrames();
        observedSurface=surface;
    }
    private static void invalidateSurfaceFrames(){
        nextPreview=0;nextFrame=0;lastVideoCapture=0;live=null;
    }
    public static boolean independentCamera(){
        if(externalRenderer==null){
            ClassLoader l=PhoneMedia.class.getClassLoader();
            externalRenderer=l.getResource("net/irisshaders/iris/Iris.class")!=null
                    ||l.getResource("net/coderbot/iris/Iris.class")!=null
                    ||l.getResource("me/jellysquid/mods/sodium/client/SodiumClientMod.class")!=null
                    ||l.getResource("net/caffeinemc/mods/sodium/client/SodiumClientMod.class")!=null
                    ||l.getResource("org/embeddedt/embeddium/Embeddium.class")!=null
                    ||l.getResource("net/optifine/Config.class")!=null;
        }
        return !externalRenderer&&!cameraFailed&&!PhoneSettings.get().compatibleCamera&&!Minecraft.useShaderTransparency();
    }
    private static void selectProfile(){
        int quality=PhoneSettings.get().videoQuality;
        if(quality==selectedQuality)return;
        selectedQuality=quality;
        changeProfile(VideoProfile.preferred(quality));
    }
    private static void changeProfile(VideoProfile next){
        profile=next;nextFrame=0;lastVideoCapture=0;pressure=0;recovery=0;
    }
    private static boolean liveDue(long now){
        return (preview||video!=null)&&VideoProfile.due(nextPreview,now);
    }
    private static boolean encodeDue(long now){
        return !BUSY.get()&&(photo!=null&&now>=captureAfter
                ||video!=null&&VideoProfile.due(nextFrame,now));
    }
    public static boolean captureDue(){
        if(video!=null)selectProfile();
        long now=System.nanoTime();
        return liveDue(now)||encodeDue(now);
    }
    /** Rear camera can copy the already rendered world before the hand and HUD. */
    public static boolean usesMainCamera(){
        if(!independentCamera())return true;
        var mc=Minecraft.getInstance();
        return !front&&mc.options.getCameraType()==CameraType.FIRST_PERSON&&mc.getCameraEntity()==mc.player;
    }
    public static TextureTarget cameraTarget(int sourceW,int sourceH){
        // Some entity passes use the main framebuffer's pixel extent, not the auxiliary viewport.
        // Match it even for video; crop and shrink only after rendering.
        var size=PhoneCameraGeometry.worldTarget(sourceW,sourceH);
        camera=resize(camera,size.width(),size.height(),true);
        return camera;
    }
    public static void useCompatibilityCamera(Throwable cause){
        cameraFailed=true;
        LOGGER.warn("SmartPhone auxiliary camera unavailable; using compatibility capture",cause);
        syncPerspective();
        PhoneClient.notice(PhoneClient.tr("Включён совместимый режим камеры","Compatibility camera enabled"));
    }
    private static void syncPerspective(){
        var options=Minecraft.getInstance().options;
        boolean active=preview||video!=null||photo!=null;
        if(active&&!independentCamera()){
            if(previous==null)previous=options.getCameraType();
            applied=front?CameraType.THIRD_PERSON_FRONT:CameraType.FIRST_PERSON;
            if(options.getCameraType()!=applied)options.setCameraType(applied);
        }else{
            if(previous!=null&&options.getCameraType()==applied)options.setCameraType(previous);
            previous=null;applied=null;
        }
        if(!inCameraPass)releaseUnusedTargets();
    }
    private static void releaseUnusedTargets(){
        if(capture!=null&&photo==null&&!preview&&video==null){capture.destroyBuffers();capture=null;}
        if(photo==null&&!preview&&video==null){
            live=null;
            if(camera!=null){camera.destroyBuffers();camera=null;}
            if(mainCopy!=null){mainCopy.destroyBuffers();mainCopy=null;}
        }
    }
    public static void reset(){
        generation++;observedSurface=null;preview=false;live=null;photo=null;video=null;front=true;zoom=1;cameraFailed=false;
        syncPerspective();
    }

    /** Call before the first-person hand pass. GUI, phone and HUD are not part of this capture. */
    public static void worldFrame(){
        Minecraft mc=Minecraft.getInstance();
        if(mc.level==null||mc.player==null)return;
        long now=System.nanoTime();
        if(!inCameraPass){
            observeSurface();
            if(video!=null)selectProfile();
        }
        if(liveDue(now)){
            nextPreview=(preview?VideoProfile.ULTRA:profile).next(nextPreview,now);
            try{
                live=inCameraPass?mc.getMainRenderTarget():copyMain(mc.getMainRenderTarget());
                if(preview)PhoneVideoDiagnostics.VIEWFINDER.frame(live.width,live.height);
            }catch(RuntimeException copyFailure){
                live=null;
                PhoneVideoDiagnostics.copyError(copyFailure);
            }
        }
        boolean still=photo!=null&&now>=captureAfter;
        boolean moving=!still&&video!=null&&VideoProfile.due(nextFrame,now);
        if(!(still||moving)||!BUSY.compareAndSet(false,true))return;
        var prefs=PhoneSettings.get();
        Consumer<String> sink=still?photo:video;
        if(still)photo=null;
        final VideoProfile target=profile;
        long cadence=moving&&lastVideoCapture!=0?now-lastVideoCapture:0;
        if(moving){nextFrame=target.next(nextFrame,now);lastVideoCapture=now;}
        final int sceneId=generation,lens=lensEpoch;
        final long request=photoRequest;
        final var frameSurface=observedSurface;
        final boolean flip=front&&prefs.mirror&&still;
        final int[] bounds=STILL[prefs.photoQuality];
        final int cap=still?PhoneWire.MAX_PHOTO:PhoneWire.MAX_FRAME;
        NativeImage pixels;
        try {
            // Lens zoom in the photo app must not crop the other participant's video feed.
            pixels=pixels(mc,moving?target.width:bounds[0],moving?target.height:bounds[1],moving?1:zoom,moving);
        } catch(RuntimeException captureFailed){
            BUSY.set(false);
            if(still){syncPerspective();sink.accept("");}
            return;
        }
        if(still)syncPerspective();
        CODEC.execute(()->{
            String data="";
            boolean reduced=false;
            int width=0,height=0;
            try(pixels){
                BufferedImage rgb=toRGB(pixels,flip);
                byte[] jpeg=compress(rgb,still?.83f:.67f);
                if(jpeg.length>cap)jpeg=compress(rgb,still?.54f:.43f);
                for(int attempt=0;jpeg.length>cap&&attempt<(moving?1:2);attempt++){
                    reduced=true;
                    int sw=Math.max(1,rgb.getWidth()*3/4),sh=Math.max(1,rgb.getHeight()*3/4);
                    // The prior pass can itself be the cached image.
                    var smaller=rgb==codecScaled?newRgb(sw,sh):fitRgb(codecScaled,sw,sh);
                    codecScaled=smaller;
                    var g=smaller.createGraphics();
                    try{g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                        g.drawImage(rgb,0,0,smaller.getWidth(),smaller.getHeight(),null);
                    }finally{g.dispose();}
                    jpeg=compress(smaller,moving?.46f:.55f);rgb=smaller;
                }
                if(jpeg.length<=cap){data=Base64.getEncoder().encodeToString(jpeg);width=rgb.getWidth();height=rgb.getHeight();}
            } catch(Exception ignored){ /* Failed media leaves no queue; a still can be retried. */ }
            final String result=data;
            final boolean shrunk=reduced;
            final int encodedWidth=width,encodedHeight=height;
            final long work=System.nanoTime()-now;
            mc.execute(()->{
                try{
                    if(sceneId!=generation||mc.level==null)return;
                    // The resize may have happened after the frame was read back but before this task ran.
                    if(frameSurface==null||!frameSurface.matches(mainSurface())){
                        observeSurface();
                        if(still&&request==photoRequest&&photo==null){
                            photo=sink;
                            captureAfter=System.nanoTime()+65_000_000L;
                            syncPerspective();
                        }
                        return;
                    }
                    if(still){if(request==photoRequest)sink.accept(result);return;}
                    if(lens!=lensEpoch)return;
                    if(moving&&video==sink){
                        if(profile==target)adapt(target,cadence,work,shrunk||result.isBlank());
                        if(!result.isBlank()){
                            sink.accept(result);
                            PhoneVideoDiagnostics.SENT.frame(encodedWidth,encodedHeight);
                        }
                    }
                }finally{BUSY.set(false);}
            });
        });
    }

    private static void adapt(VideoProfile target,long cadence,long work,boolean reduced){
        long period=target.period();
        if(reduced||cadence>period*5/3||work>period*9/10)pressure=Math.min(30,pressure+(reduced?2:1));
        else pressure=Math.max(0,pressure-1);
        if(pressure>=8&&target.lower()!=target){
            changeProfile(target.lower());return;
        }
        VideoProfile maximum=VideoProfile.preferred(selectedQuality);
        if(target.ordinal()>=maximum.ordinal())return;
        VideoProfile higher=target.higher();
        if(!reduced&&cadence!=0&&cadence<period*6/5&&work<higher.period()/2)recovery++;
        else recovery=Math.max(0,recovery-4);
        // Asymmetric hysteresis: at least several seconds of spare capacity before trying a higher tier.
        if(recovery>=target.fps*7)changeProfile(higher);
    }

    /** Main framebuffer cannot be used as a live texture while the game draws its GUI into it. */
    private static RenderTarget copyMain(RenderTarget source){
        double scale=Math.min(1d,Math.min(1920d/source.width,1080d/source.height));
        int w=Math.max(1,(int)Math.round(source.width*scale));
        int h=Math.max(1,(int)Math.round(source.height*scale));
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int texture=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int[] viewport=new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        try{
            mainCopy=resize(mainCopy,w,h,false);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,source.frameBufferId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,mainCopy.frameBufferId);
            GL30.glBlitFramebuffer(0,0,source.width,source.height,0,0,w,h,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_LINEAR);
            return mainCopy;
        }finally{
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            com.mojang.blaze3d.systems.RenderSystem.bindTexture(texture);
            com.mojang.blaze3d.systems.RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }

    private static TextureTarget resize(TextureTarget target,int width,int height,boolean depth){
        if(target!=null&&target.width==width&&target.height==height)return target;
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        if(target==null)target=new TextureTarget(width,height,depth,Minecraft.ON_OSX);
        else target.resize(width,height,Minecraft.ON_OSX);
        target.setFilterMode(GL11.GL_LINEAR);
        // TextureTarget resize deletes the old attachment (possibly the previous binding).
        com.mojang.blaze3d.systems.RenderSystem.bindTexture(GL11.glIsTexture(previous)?previous:0);
        return target;
    }

    private static NativeImage pixels(Minecraft mc,int maxW,int maxH,double zoom,boolean portrait) {
        var source=mc.getMainRenderTarget();
        var region=PhoneCameraGeometry.readback(source.width,source.height,maxW,maxH,zoom,portrait);
        int w=region.output().width(),h=region.output().height();
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int texture=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int[] viewport=new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        try{
            if(zoom==1&&w==source.width&&h==source.height)return Screenshot.takeScreenshot(source);
            if(capture==null)capture=new TextureTarget(w,h,false,Minecraft.ON_OSX);
            else if(capture.width!=w||capture.height!=h)capture.resize(w,h,Minecraft.ON_OSX);
            int left=region.left(),bottom=region.bottom();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,source.frameBufferId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,capture.frameBufferId);
            GL30.glBlitFramebuffer(left,bottom,left+region.cropWidth(),bottom+region.cropHeight(),0,0,w,h,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_LINEAR);
            return Screenshot.takeScreenshot(capture);
        }finally{
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            com.mojang.blaze3d.systems.RenderSystem.bindTexture(texture);
            com.mojang.blaze3d.systems.RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }

    private static BufferedImage newRgb(int w,int h){return new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);}
    private static BufferedImage fitRgb(BufferedImage image,int w,int h){
        return image==null||image.getWidth()!=w||image.getHeight()!=h?newRgb(w,h):image;
    }
    private static BufferedImage toRGB(NativeImage src,boolean flip){
        int w=src.getWidth(),h=src.getHeight();
        var image=codecRgb=fitRgb(codecRgb,w,h);
        int[] source=src.getPixelsRGBA();
        int[] output=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        if(flip){
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int abgr=source[y*w+w-1-x];
                output[y*w+x]=((abgr&255)<<16)|(abgr&0x00ff00)|((abgr>>>16)&255);
            }
        }else{
            for(int i=0;i<source.length;i++){
                int abgr=source[i];
                output[i]=((abgr&255)<<16)|(abgr&0x00ff00)|((abgr>>>16)&255);
            }
        }
        return image;
    }
    private static byte[] compress(BufferedImage image,float quality)throws Exception{
        if(jpegWriter==null){
            var candidates=ImageIO.getImageWritersByFormatName("jpeg");
            if(!candidates.hasNext())throw new IllegalStateException("JPEG codec unavailable");
            jpegWriter=candidates.next();
        }
        CODEC_BYTES.reset();
        try(var dst=new MemoryCacheImageOutputStream(CODEC_BYTES)){
            jpegWriter.setOutput(dst);
            var params=jpegWriter.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);params.setCompressionQuality(quality);
            jpegWriter.write(null,new IIOImage(image,null,null),params);dst.flush();
            return CODEC_BYTES.toByteArray();
        }catch(Exception failed){
            jpegWriter.dispose();jpegWriter=null;throw failed;
        }finally{
            if(jpegWriter!=null)jpegWriter.setOutput(null);
        }
    }
}
