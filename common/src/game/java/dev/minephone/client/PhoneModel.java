package dev.minephone.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;

/** Solid rounded-corner 3D model with a recessed, emissive MineOS display. No held stack. */
public final class PhoneModel {
    public static final float HEIGHT=.254f;
    static final float DISPLAY_X=.155f, DISPLAY_Y=.23024f, DISPLAY_Z=.021f;
    private static final float X=.171f, Y=HEIGHT, BODY_Z=.015f;
    private static final float R=.012f;
    private static final float SHOULDER=.0024f;
    private static final int CORNER_SEGMENTS=6;
    private static final float[][] OUTER=outline(X,Y,R);
    private static final float[][] INSET=outline(X-SHOULDER,Y-SHOULDER,R-SHOULDER);
    private static final RenderType SHELL=RenderType.entityCutoutNoCull(
            new ResourceLocation("smartphone","textures/phone/assembly.png"));
    private static final RenderType LIVE=RenderType.entityTranslucentEmissive(PhoneDisplay.SURFACE);

    private PhoneModel(){}
    public static void draw(PoseStack pose,MultiBufferSource buffers,int light){draw(pose,buffers,light,false);}

    public static void draw(PoseStack pose,MultiBufferSource buffers,int light,boolean localDisplay){
        var shell=buffers.getBuffer(SHELL);var p=pose.last();
        for(int i=0;i<OUTER.length;i++){
            int next=(i+1)%OUTER.length;
            float[] a=OUTER[i], b=OUTER[next], u=INSET[i], v=INSET[next];
            float dx=b[0]-a[0], dy=b[1]-a[1], length=(float)Math.sqrt(dx*dx+dy*dy);
            float nx=dy/length, ny=-dx/length;
            float rail=BODY_Z-SHOULDER;
            quad(shell,p,light,nx,ny,0,0x26303d,
                    a[0],a[1],-rail,b[0],b[1],-rail,b[0],b[1],rail,a[0],a[1],rail,0,0,.49f,1);
            // Narrow metal shoulders meet the flat glass and rear panel without cutting into the screen.
            quad(shell,p,light,nx*.707f,ny*.707f,.707f,0x384353,
                    a[0],a[1],rail,b[0],b[1],rail,v[0],v[1],BODY_Z,u[0],u[1],BODY_Z,0,0,.49f,1);
            quad(shell,p,light,nx*.707f,ny*.707f,-.707f,0x1e2735,
                    u[0],u[1],-BODY_Z,v[0],v[1],-BODY_Z,b[0],b[1],-rail,a[0],a[1],-rail,0,0,.49f,1);
            quad(shell,p,light,0,0,1,0x090b10,0,0,BODY_Z,u[0],u[1],BODY_Z,v[0],v[1],BODY_Z,0,0,BODY_Z,0,0,.49f,1);
            quad(shell,p,light,0,0,-1,0x161b26,0,0,-BODY_Z,v[0],v[1],-BODY_Z,u[0],u[1],-BODY_Z,0,0,-BODY_Z,0,0,.49f,1);
        }
        // Raised side controls and a shallow bottom port.
        cuboid(shell,p,light,X-.001f,.086f,-.008f,X+.006f,.151f,.007f,0x3e4655);
        cuboid(shell,p,light,-X-.006f,.119f,-.008f,-X+.001f,.156f,.007f,0x3e4655);
        cuboid(shell,p,light,-X-.006f,.070f,-.008f,-X+.001f,.108f,.007f,0x3e4655);
        cuboid(shell,p,light,-.024f,-Y-.001f,-.005f,.024f,-Y+.001f,.005f,0x0c1019);
        // Front camera and receiver, beyond the active display rectangle.
        disc(shell,p,light,-.066f,.242f,BODY_Z+.003f,.0066f,0x4b6b8a,false);
        disc(shell,p,light,-.066f,.242f,BODY_Z+.004f,.0043f,0x080e1b,false);
        rect(shell,p,light,-.039f,.240f,.039f,.2435f,BODY_Z+.003f,0x070c13,false,0,0,.49f,1);
        // Camera island, three stepped lenses, flash and back trim.
        cuboid(shell,p,light,.049f,.089f,-.035f,.147f,.229f,-BODY_Z,0x192638);
        backLens(shell,p,light,.077f,.193f,.025f);
        backLens(shell,p,light,.119f,.157f,.020f);
        backLens(shell,p,light,.077f,.121f,.021f);
        disc(shell,p,light,.119f,.207f,-.037f,.010f,0xc9be8d,true);
        rect(shell,p,light,-.059f,-.216f,.059f,-.212f,-BODY_Z-.002f,0x75809a,true,0,0,.49f,1);
        rect(shell,p,light,-.024f,-.226f,.024f,-.224f,-BODY_Z-.002f,0x5c6983,true,0,0,.49f,1);

        if(localDisplay&&PhoneDisplay.live()){
            int glow=PhoneDisplay.displayLight();
            // The screen emits light. Use a display normal aimed into the two item lights rather than
            // the front glass normal, which would otherwise darken even white pages like the metal shell.
            quad(buffers.getBuffer(LIVE),p,LightTexture.FULL_BRIGHT,0,1,0,(glow<<16)|(glow<<8)|glow,
                    -DISPLAY_X,-DISPLAY_Y,DISPLAY_Z,DISPLAY_X,-DISPLAY_Y,DISPLAY_Z,
                    DISPLAY_X,DISPLAY_Y,DISPLAY_Z,-DISPLAY_X,DISPLAY_Y,DISPLAY_Z,0,1,1,0);
        }else{
            rect(shell,p,LightTexture.FULL_BRIGHT,-DISPLAY_X,-DISPLAY_Y,DISPLAY_X,DISPLAY_Y,
                    DISPLAY_Z,0xbabed9,false,.52f,0,.99f,.99f);
            rect(shell,p,LightTexture.FULL_BRIGHT,-.04f,-.217f,.04f,-.214f,
                    DISPLAY_Z+.001f,0x7169a3,false,0,0,.49f,1);
        }
    }
    private static float[][] outline(float x,float y,float radius){
        float[][] points=new float[4*(CORNER_SEGMENTS+1)][2];
        for(int corner=0;corner<4;corner++){
            float cx=(corner<2?1:-1)*(x-radius);
            float cy=(corner==1||corner==2?1:-1)*(y-radius);
            for(int step=0;step<=CORNER_SEGMENTS;step++){
                double angle=(corner-1+step/(double)CORNER_SEGMENTS)*Math.PI/2;
                points[corner*(CORNER_SEGMENTS+1)+step]=new float[]{
                        cx+radius*(float)Math.cos(angle),cy+radius*(float)Math.sin(angle)};
            }
        }
        return points;
    }
    private static void backLens(VertexConsumer v,PoseStack.Pose p,int light,float x,float y,float r){
        disc(v,p,light,x,y,-.037f,r+.004f,0x5e728d,true);
        disc(v,p,light,x,y,-.038f,r,0x05080f,true);
        disc(v,p,light,x,y,-.039f,r*.63f,0x18395b,true);
        disc(v,p,light,x-r*.19f,y+r*.16f,-.040f,r*.22f,0x4c6a93,true);
    }
    private static void disc(VertexConsumer out,PoseStack.Pose p,int light,float x,float y,float z,float r,int color,boolean back){
        float side=back?-1:1;
        for(int n=0;n<12;n++){
            double a=n*Math.PI/6,b=(n+1)*Math.PI/6;
            quad(out,p,light,0,0,side,color,x,y,z,
                    x+r*(float)Math.cos(a),y+r*(float)Math.sin(a),z,
                    x+r*(float)Math.cos(b),y+r*(float)Math.sin(b),z,x,y,z,0,0,.49f,1);
        }
    }
    private static void rect(VertexConsumer out,PoseStack.Pose p,int light,float x0,float y0,float x1,float y1,float z,
                             int tint,boolean back,float u0,float vTop,float u1,float vBottom){
        quad(out,p,light,0,0,back?-1:1,tint,x0,y0,z,x1,y0,z,x1,y1,z,x0,y1,z,u0,vTop,u1,vBottom);
    }
    private static void cuboid(VertexConsumer out,PoseStack.Pose p,int light,float x0,float y0,float z0,float x1,float y1,float z1,int tint){
        rect(out,p,light,x0,y0,x1,y1,z0,tint,true,0,0,.49f,1);
        rect(out,p,light,x0,y0,x1,y1,z1,tint,false,0,0,.49f,1);
        quad(out,p,light,-1,0,0,tint,x0,y0,z0,x0,y0,z1,x0,y1,z1,x0,y1,z0,0,0,.49f,1);
        quad(out,p,light,1,0,0,tint,x1,y0,z1,x1,y0,z0,x1,y1,z0,x1,y1,z1,0,0,.49f,1);
        quad(out,p,light,0,1,0,tint,x0,y1,z1,x1,y1,z1,x1,y1,z0,x0,y1,z0,0,0,.49f,1);
        quad(out,p,light,0,-1,0,tint,x0,y0,z0,x1,y0,z0,x1,y0,z1,x0,y0,z1,0,0,.49f,1);
    }
    private static void quad(VertexConsumer sink,PoseStack.Pose p,int light,float nx,float ny,float nz,int color,
                             float ax,float ay,float az,float bx,float by,float bz,float cx,float cy,float cz,
                             float dx,float dy,float dz,float u0,float vTop,float u1,float vBottom) {
        vertex(sink,p,light,nx,ny,nz,color,ax,ay,az,u0,vBottom);
        vertex(sink,p,light,nx,ny,nz,color,bx,by,bz,u1,vBottom);
        vertex(sink,p,light,nx,ny,nz,color,cx,cy,cz,u1,vTop);
        vertex(sink,p,light,nx,ny,nz,color,dx,dy,dz,u0,vTop);
    }
    private static void vertex(VertexConsumer sink,PoseStack.Pose p,int light,float nx,float ny,float nz,int color,float x,float y,float z,float u,float v){
        sink.vertex(p.pose(),x,y,z).color((color>>16)&255,(color>>8)&255,color&255,255)
                .uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(p.normal(),nx,ny,nz).endVertex();
    }
}
