package dev.minephone;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PhoneCameraGeometryTest {
    @Test void fullSizeWorldTargetIsIndependentOfPhotoQualityAndZoom() {
        int[][] windows={{700,520},{1920,1080},{2560,1440},{3440,1440},{1080,1920}};
        for(int[] window:windows)
            assertEquals(new PhoneCameraGeometry.Size(window[0],window[1]),
                    PhoneCameraGeometry.worldTarget(window[0],window[1]));
    }

    @Test void gpuViewfinderMaintainsItsOpticalAxisAndDoesNotStretchAcrossEnterFullscreen() {
        int[][] windows={{700,520},{1920,1080},{2560,1440},{3440,1440},{1080,1920}};
        for(int[] window:windows)
            for(int step=0;step<=5;step++){
                double zoom=1+step*.25;
                var region=PhoneCameraGeometry.previewCrop(window[0],window[1],206,207,zoom,false);
                assertEquals(.5,(region.left()+region.right())/2,.00001);
                assertEquals(.5,(region.bottom()+region.top())/2,.00001);
                double cropWidth=window[0]*(region.right()-region.left());
                double cropHeight=window[1]*(region.top()-region.bottom());
                assertEquals(206d/207d,cropWidth/cropHeight,.00001);
                double effectiveZoom=Math.min(window[0]/cropWidth,window[1]/cropHeight);
                assertEquals(zoom,effectiveZoom,.00001);
            }
    }

    @Test void selfieMirrorsHorizontallyAndFramebufferTopIsPositiveV() {
        var rear=PhoneCameraGeometry.previewCrop(500,500,500,500,2,false);
        var front=PhoneCameraGeometry.previewCrop(500,500,500,500,2,true);
        assertEquals(.25f,rear.left()); assertEquals(.75f,rear.right());
        assertEquals(.75f,rear.top()); assertEquals(.25f,rear.bottom());
        assertEquals(rear.left(),front.right()); assertEquals(rear.right(),front.left());
        assertEquals(rear.top(),front.top()); assertEquals(rear.bottom(),front.bottom());
    }

    @Test void stillRemainsInPhotoBudgetWithZoom() {
        var photo=PhoneCameraGeometry.readback(1920,1080,768,432,1.75,false);
        assertEquals(1920/2d,photo.left()+photo.cropWidth()/2d,.5);
        assertEquals(1080/2d,photo.bottom()+photo.cropHeight()/2d,.5);
        assertEquals(new PhoneCameraGeometry.Size(768,432),photo.output());
    }

    @Test void oldFramesCannotCrossResizeOrFullscreenEvenWithAReusedGlName() {
        Object target=new Object();
        var original=new PhoneCameraGeometry.Surface(target,12,1280,720,false,4);
        assertTrue(original.matches(new PhoneCameraGeometry.Surface(target,12,1280,720,false,4)));
        assertFalse(original.matches(new PhoneCameraGeometry.Surface(target,12,1920,1080,true,5)));
        assertFalse(original.matches(new PhoneCameraGeometry.Surface(target,12,1280,720,true,4)));
        assertFalse(original.matches(new PhoneCameraGeometry.Surface(target,12,1280,720,false,5)));
        assertFalse(original.matches(new PhoneCameraGeometry.Surface(new Object(),12,1280,720,false,4)));
        assertFalse(original.matches(new PhoneCameraGeometry.Surface(target,13,1280,720,false,4)));
    }

    @Test void videoUsesFullSourceSurfaceThenPortraitCropForTransport() {
        var source=PhoneCameraGeometry.worldTarget(1920,1080);
        for(var mode: VideoProfile.values()){
            var crop=PhoneCameraGeometry.readback(source.width(),source.height(),mode.width,mode.height,1,true);
            assertTrue(crop.left()>0);
            assertEquals(0,crop.bottom());
            assertEquals(source.width()/2d,crop.left()+crop.cropWidth()/2d,.5);
            assertTrue(crop.output().width()<=mode.width&&crop.output().height()<=mode.height);
            assertEquals(mode.width/(double)mode.height,crop.output().width()/(double)crop.output().height(),.005);
        }
    }
}
