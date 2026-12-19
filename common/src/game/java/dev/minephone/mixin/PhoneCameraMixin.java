package dev.minephone.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.minephone.client.PhoneDisplay;
import dev.minephone.client.PhoneMedia;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class PhoneCameraMixin {
    @Shadow @Final @Mutable private Camera mainCamera;
    @Shadow private boolean renderHand;
    @Shadow public abstract void renderLevel(float delta,long time,PoseStack pose);
    @Unique private Camera smartphone$lens;
    @Unique private boolean smartphone$usedMainFrame;

    /** Minecraft normally takes the window aspect, not the current offscreen camera target. */
    @ModifyArg(method="getProjectionMatrix",at=@At(value="INVOKE",
            target="Lorg/joml/Matrix4f;setPerspective(FFFF)Lorg/joml/Matrix4f;",remap=false),index=1,require=0)
    private float smartphone$auxiliaryAspect(float aspect){
        if(!PhoneMedia.inCameraPass())return aspect;
        RenderTarget target=Minecraft.getInstance().getMainRenderTarget();
        return (float)target.width/target.height;
    }

    @Inject(method="renderLevel",at=@At("HEAD"))
    private void smartphone$chooseLens(float partialTick,long time,PoseStack pose,CallbackInfo ci){
        if(!PhoneMedia.inCameraPass())smartphone$usedMainFrame=false;
        PhoneMedia.beforeWorld();
    }

    @Inject(method="renderLevel",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/renderer/GameRenderer;renderItemInHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/Camera;F)V"),require=0)
    private void smartphone$beforeHand(float partialTick,long time,PoseStack pose,CallbackInfo ci){
        if(!PhoneMedia.inCameraPass()&&PhoneMedia.usesMainCamera()&&PhoneMedia.captureDue()){
            smartphone$usedMainFrame=true;
            PhoneMedia.worldFrame();
        }
    }

    @Inject(method="renderLevel",at=@At("TAIL"))
    private void smartphone$afterWorld(float partialTick,long time,PoseStack pose,CallbackInfo ci){
        if(PhoneMedia.inCameraPass()){
            PhoneMedia.worldFrame();
            return;
        }
        if(!PhoneMedia.captureDue()||smartphone$usedMainFrame)return;
        if(PhoneMedia.usesMainCamera()){
            // TAIL is the fallback when the game skips its first-person hand pass.
            PhoneMedia.worldFrame();
            return;
        }
        Minecraft mc=Minecraft.getInstance();
        RenderTarget old=mc.getMainRenderTarget();
        int[] viewport=new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            RenderTarget extra=PhoneMedia.cameraTarget(old.width,old.height);
            if(extra==null)return;
            Camera previousLens=mainCamera;
            var previousType=mc.options.getCameraType();
            var previousSorting=RenderSystem.getVertexSorting();
            var previousProjection=new Matrix4f(RenderSystem.getProjectionMatrix());
            var previousRotation=new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
            boolean oldHand=renderHand;
            var mcAccess=(PhoneRenderTargetAccess)(Object)mc;
            var modelStack=RenderSystem.getModelViewStack();
            modelStack.pushPose();
            PhoneMedia.setCameraPass(true);
            PhoneDisplay.captureSuppressed(true);
            mc.getProfiler().push("smartphone_camera");
            try{
                extra.clear(Minecraft.ON_OSX);
                mcAccess.smartphone$mainTarget(extra);
                extra.bindWrite(true);
                // Vanilla front view mirrors yaw and negates avatar pitch, so look up to aim down.
                mc.options.setCameraType(PhoneMedia.wantsSelfie()?CameraType.THIRD_PERSON_FRONT:CameraType.FIRST_PERSON);
                if(smartphone$lens==null)smartphone$lens=new Camera();
                // renderLevel asks for FOV before running its normal Camera.setup call.
                smartphone$lens.setup(mc.level,mc.player,PhoneMedia.wantsSelfie(),PhoneMedia.wantsSelfie(),partialTick);
                mainCamera=smartphone$lens;
                renderHand=false;
                // No nested world ticks, distant-world subscriptions, GUI, or capture of the physical phone.
                renderLevel(partialTick,System.nanoTime(),new PoseStack());
            }finally{
                renderHand=oldHand;mainCamera=previousLens;
                mcAccess.smartphone$mainTarget(old);
                mc.options.setCameraType(previousType);
                PhoneDisplay.captureSuppressed(false);
                PhoneMedia.setCameraPass(false);
                mc.getProfiler().pop();
                modelStack.popPose();RenderSystem.applyModelViewMatrix();
                RenderSystem.setProjectionMatrix(previousProjection,previousSorting);
                RenderSystem.setInverseViewRotationMatrix(previousRotation);
            }
        }catch(RuntimeException|LinkageError incompatible){
            PhoneMedia.useCompatibilityCamera(incompatible);
        }finally{
            // The caller can be mid-render; restore the actual state, not the logical GLFW size.
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
}
