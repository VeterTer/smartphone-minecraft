package dev.minephone.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.minephone.DisplayMapping;
import dev.minephone.HandsetFacing;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Off-screen MineOS canvas and perspective-correct hit testing for the physical display. */
public final class PhoneDisplay {
    public static final int WIDTH=206, HEIGHT=306;
    static final ResourceLocation SURFACE=new ResourceLocation("smartphone","display/live");
    private static final long TRANSITION=375_000_000L;
    private static final Point OUTSIDE=new Point(-1,-1);
    private static final Map<UUID,Motion> ARMS=new HashMap<>();
    private static DisplayMapping.Quad pointerQuad;
    private static long lastWorldProjection;
    private static boolean captureSuppressed, ready;
    private static TextureTarget target;
    private static float scale=1,offsetX,offsetY,animation=1,brightness=1;
    private static long shutterAt, ringAt, lastHandsetMotion, lastPoseUpdate;
    private static float carryBlend;

    @FunctionalInterface public interface Canvas { void render(GuiGraphics graphics,int mouseX,int mouseY,float delta); }
    public record Point(double x,double y) {}
    private static final class Motion {
        boolean target;
        float from;
        long changed;
        long touched;
        float sample(long now){
            float t=clamp((float)(now-changed)/TRANSITION,0,1);
            float eased=t*t*(3-2*t);
            return from+((target?1:0)-from)*eased;
        }
    }
    private PhoneDisplay(){}

    public static void configure(float size,float x,float y,float motion,float light){
        scale=clamp(size,.75f,1.2f);
        offsetX=clamp(x,-.15f,.15f);
        offsetY=clamp(y,-.1f,.1f);
        animation=clamp(motion,0,1);
        brightness=clamp(light,.35f,1.2f);
    }

    public static boolean captureSuppressed(){return captureSuppressed;}
    public static void captureSuppressed(boolean value){captureSuppressed=value;}
    public static void shutter(){shutterAt=System.nanoTime();}
    public static void ring(){ringAt=System.nanoTime();}
    public static boolean live(){return ready && target!=null;}
    static int displayLight(){return Math.min(255,Math.round(brightness*242));}

    public static float raised(UUID id) {
        if(id==null)return 0;
        boolean up=PhoneClient.isRaised(id);
        long now=System.nanoTime();
        Motion motion=ARMS.get(id);
        if(motion==null){
            if(!up)return 0;
            if(ARMS.size()>96)ARMS.values().removeIf(state->now-state.touched>2_000_000_000L);
            if(ARMS.size()>2048)return 0;
            motion=new Motion();
            ARMS.put(id,motion);
        }
        if(up!=motion.target){
            motion.from=motion.sample(now);
            motion.changed=now;
            motion.target=up;
        }
        motion.touched=now;
        float progress=animation==0?(up?1:0):motion.sample(now);
        if(!up&&progress<=0)ARMS.remove(id);
        return progress;
    }

    public static void reset(){
        pointerQuad=null; lastWorldProjection=0; ready=false; captureSuppressed=false;
        shutterAt=ringAt=lastHandsetMotion=lastPoseUpdate=0; carryBlend=0;
        ARMS.clear();
        if(target!=null){
            Minecraft.getInstance().getTextureManager().release(SURFACE);
            target.destroyBuffers();
            target=null;
        }
    }

    public static void render(GuiGraphics graphics,int mouseX,int mouseY,float delta,Canvas canvas){
        Minecraft mc=Minecraft.getInstance();
        graphics.flush();
        // A front-facing 3D handset is also available when another camera mode suppresses vanilla hand rendering.
        boolean fallback=System.nanoTime()-lastWorldProjection>140_000_000L || !mc.options.getCameraType().isFirstPerson();
        Handset fallbackFrame=fallback?handset():null;
        float fallbackProgress=fallback&&mc.player!=null?raised(mc.player.getUUID()):0;
        if(fallback)fallbackPose(graphics.pose(),fallbackFrame,fallbackProgress);
        Point local=pointer(mouseX,mouseY);
        ensureTarget(mc);
        RenderTarget main=mc.getMainRenderTarget();
        Matrix4f projection=new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting sorting=RenderSystem.getVertexSorting();
        GuiGraphics out=new GuiGraphics(mc,mc.renderBuffers().bufferSource());
        try {
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0,WIDTH,HEIGHT,0,1000,21000),VertexSorting.ORTHOGRAPHIC_Z);
            canvas.render(out,(int)Math.floor(local.x),(int)Math.floor(local.y),delta);
            out.flush();
            ready=true;
        } finally {
            RenderSystem.setProjectionMatrix(projection,sorting);
            main.bindWrite(true);
            RenderSystem.setShaderColor(1,1,1,1);
        }
        if(fallback){
            PoseStack pose=graphics.pose();
            float fogStart=RenderSystem.getShaderFogStart(),fogEnd=RenderSystem.getShaderFogEnd();
            pose.pushPose();
            try{
                RenderSystem.setShaderFogStart(50_000);
                RenderSystem.setShaderFogEnd(51_000);
                applyFallback(pose,fallbackFrame,fallbackProgress);
                PhoneModel.draw(pose,mc.renderBuffers().bufferSource(),LightTexture.FULL_BRIGHT,true);
                graphics.flush();
            }finally{
                pose.popPose();
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
            }
        }
    }

    private static void ensureTarget(Minecraft mc){
        if(target!=null)return;
        target=new TextureTarget(WIDTH*3,HEIGHT*3,true,Minecraft.ON_OSX);
        target.setClearColor(.027f,.035f,.054f,1);
        mc.getTextureManager().register(SURFACE,new AbstractTexture(){
            public void load(ResourceManager resources){}
            public int getId(){return target==null ? 0 : target.getColorTextureId();}
        });
    }

    private static void fallbackPose(PoseStack pose,Handset frame,float progress){
        pose.pushPose();
        try{applyFallback(pose,frame,progress);pointerQuad=sampleQuad(pose);}
        finally{pose.popPose();}
    }
    private record Handset(float x,float y,float height,float roll) {}

    private static float inset(float preferred,float half,float padding){
        float margin=Math.min(.49f,half+padding);
        return clamp(preferred,margin,1-margin);
    }
    private static Handset handset(){
        var mc=Minecraft.getInstance();
        var player=mc.player;
        var input=player==null?null:player.input;
        long now=System.nanoTime();
        if(input!=null&&(Math.abs(input.forwardImpulse)+Math.abs(input.leftImpulse)>.02f||input.jumping))
            lastHandsetMotion=now;
        // Steady framing for in-phone controls and carry it to the left when walking.
        // Leave it parked at the lower-left during short pauses between steps.
        float target=PhoneClient.handheld()||(lastHandsetMotion!=0&&now-lastHandsetMotion<475_000_000L)?1:0;
        if(lastPoseUpdate==0 || animation==0)carryBlend=target;
        else {
            double elapsed=Math.min(0.1,Math.max(0,(now-lastPoseUpdate)*1e-9));
            carryBlend+=(target-carryBlend)*(float)(1-Math.exp(-elapsed*12));
        }
        lastPoseUpdate=now;
        float t=carryBlend;
        var window=mc.getWindow();
        float aspect=(float)window.getGuiScaledWidth()/Math.max(1,window.getGuiScaledHeight());
        float height=Math.min(.765f,mix(.735f,.53f,t)*scale);
        float halfH=height/2;
        float halfW=halfH*.70f/Math.max(.5f,aspect);
        float x=inset(mix(.443f,.235f,t)+offsetX,halfW,.039f);
        float y=inset(mix(.508f,.658f,t)+offsetY,halfH,.063f);
        return new Handset(x,y,height,mix(-.8f,-5.7f,t));
    }

    private static void applyFallback(PoseStack pose,Handset frame,float progress){
        var mc=Minecraft.getInstance();
        int w=mc.getWindow().getGuiScaledWidth(),h=mc.getWindow().getGuiScaledHeight();
        float s=h*frame.height/(2*PhoneModel.HEIGHT);
        pose.translate(w*frame.x,h*(frame.y+(1-progress)*.72),25);
        pose.scale(s,-s,s);
        // HUD projection is orthographic: its rays are parallel, so +Z always points at the eye.
        // Keep the same portrait roll and transform for both drawing and pointer projection.
        pose.mulPose(facing(0,0,-1,frame.roll+(1-progress)*18*animation));
    }

    private static Quaternionf facing(float x,float y,float z,float roll) {
        HandsetFacing.Angles angles=HandsetFacing.towardsEye(x,y,z);
        return new Quaternionf().rotateY(angles.yaw()).rotateX(angles.pitch())
                .rotateZ((float)Math.toRadians(roll));
    }

    public record Grip(Vector3f position,float resize,Quaternionf rotation) {}
    public static Grip grip(PoseStack pose,float progress,float stepBob){
        Matrix4f projection=RenderSystem.getProjectionMatrix();
        float px=Math.abs(projection.m00()),py=Math.abs(projection.m11());
        if(!Float.isFinite(px)||!Float.isFinite(py)||px<.05f||py<.05f){px=.8f;py=1.4f;}
        float z=-.68f;
        Handset frame=handset();
        float resize=frame.height*(-z)/(py*PhoneModel.HEIGHT);
        float age=(float)((System.nanoTime()%1_000_000_000_000L)*1e-9);
        float shutter=decay(shutterAt,300_000_000L),ring=decay(ringAt,700_000_000L);
        float roll=frame.roll+(1-progress)*18*animation;
        roll+=animation*(.25f*(float)Math.sin(age*1.8f)+stepBob*1.4f+shutter*6f+ring*(float)Math.sin(age*27)*2.8f);
        float preferredX=(2*frame.x-1)*(-z)/px;
        float preferredY=(1-2*frame.y)*(-z)/py+animation*stepBob*.009f-shutter*.025f*animation;
        float x=preferredX,y=preferredY;
        // Test the shell at the actual eye-facing rotation. If the preferred position would clip,
        // search back towards the center, keeping the largest tested offset that fits.
        if(!fits(x,y,z,resize,roll,px,py)){
            // Prefer a small size reduction to pulling the lower-left carrying pose
            // all the way back into the center on particularly narrow windows.
            for(int i=0;i<3&&!fits(preferredX*.8f,preferredY*.8f,z,resize,roll,px,py);i++)resize*=.93f;
            while(!fits(0,0,z,resize,roll,px,py))resize*=.93f;
            float low=0,high=1;
            for(int i=0;i<14;i++){
                float mid=(low+high)*.5f;
                if(fits(preferredX*mid,preferredY*mid,z,resize,roll,px,py))low=mid;
                else high=mid;
            }
            x=preferredX*low;y=preferredY*low;
        }
        x-=(1-progress)*.09f;
        y-=(1-progress)*.94f;

        // Vanilla's hand matrix includes view bob; cancel its rigid transform so it cannot
        // change where the handset faces. Keep our intentional carry sway and raise animation.
        var toLocal=new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()).invert();
        var localCenter=toLocal.transformPosition(new Vector3f(x,y,z));
        var localRotation=toLocal.getUnnormalizedRotation(new Quaternionf()).normalize()
                .mul(facing(x,y,z,roll));
        return new Grip(localCenter,resize,localRotation);
    }

    private static boolean fits(float x,float y,float z,float resize,float roll,float px,float py){
        var body=new Matrix4f().rotation(facing(x,y,z,roll)).scale(resize);
        var corner=new Vector4f();
        for(int i=0;i<8;i++){
            body.transform(corner.set((i&1)==0?-.178f:.178f,
                    (i&2)==0?-PhoneModel.HEIGHT:PhoneModel.HEIGHT,
                    (i&4)==0?-.041f:PhoneModel.DISPLAY_Z,1));
            float depth=-z-corner.z;
            float qx=(x+corner.x)*px,qy=(y+corner.y)*py;
            if(depth<=0||Math.abs(qx)>.94f*depth||qy<-.87f*depth||qy>.94f*depth)return false;
        }
        return true;
    }

    private static float mix(float from,float to,float t){return from+(to-from)*t;}

    private static float decay(long when,long length){
        return when==0?0:clamp(1-(float)(System.nanoTime()-when)/length,0,1);
    }

    public static void mark(PoseStack pose){
        pointerQuad=sampleQuad(pose);
        lastWorldProjection=System.nanoTime();
    }
    private static DisplayMapping.Quad sampleQuad(PoseStack pose){
        Matrix4f clip = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose.last().pose());
        float x=PhoneModel.DISPLAY_X,y=PhoneModel.DISPLAY_Y,z=PhoneModel.DISPLAY_Z;
        DisplayMapping.Vertex a=project(clip,-x,y,z),b=project(clip,x,y,z),c=project(clip,x,-y,z),d=project(clip,-x,-y,z);
        return a==null||b==null||c==null||d==null?null:new DisplayMapping.Quad(a,b,c,d);
    }
    private static DisplayMapping.Vertex project(Matrix4f clip,float x,float y,float z){
        Vector4f point=clip.transform(new Vector4f(x,y,z,1));
        if(!Float.isFinite(point.w)||point.w<=.0001f)return null;
        double inv=1/point.w;
        var win=Minecraft.getInstance().getWindow();
        return new DisplayMapping.Vertex((point.x*inv*.5+.5)*win.getGuiScaledWidth(),
                (.5-point.y*inv*.5)*win.getGuiScaledHeight(),inv);
    }

    public static Point pointer(double guiX,double guiY){
        var point=DisplayMapping.coordinates(pointerQuad,guiX,guiY);
        if(point==null)return OUTSIDE;
        return new Point(Math.min(WIDTH-.0001,point.u()*WIDTH),Math.min(HEIGHT-.0001,point.v()*HEIGHT));
    }
    private static float clamp(float f,float min,float max){return Float.isFinite(f)?Math.max(min,Math.min(max,f)):min;}
}
