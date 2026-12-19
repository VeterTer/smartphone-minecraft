package dev.minephone;

/** Pixel geometry shared by the independent camera and its bounded JPEG readback. */
public final class PhoneCameraGeometry {
    private PhoneCameraGeometry() {}

    public record Size(int width, int height) {}
    public record Readback(int left, int bottom, int cropWidth, int cropHeight, Size output) {}
    public record PreviewCrop(float left,float right,float top,float bottom) {}

    /** Centered cover crop, with framebuffer V=1 at the top and optional selfie mirroring. */
    public static PreviewCrop previewCrop(int width,int height,int outputWidth,int outputHeight,double zoom,boolean mirror){
        if(width<1||height<1||outputWidth<1||outputHeight<1)throw new IllegalArgumentException("Positive camera dimensions required");
        double aspect=outputWidth/(double)outputHeight;
        zoom=Double.isFinite(zoom)?Math.max(1,zoom):1;
        double cw=Math.min(1,height*aspect/width)/zoom;
        double ch=Math.min(1,width/aspect/height)/zoom;
        float left=(float)((1-cw)/2),right=(float)((1+cw)/2);
        return new PreviewCrop(mirror?right:left,mirror?left:right,(float)((1+ch)/2),(float)((1-ch)/2));
    }

    /** A capture cannot outlive a reconfigured main framebuffer, even if its GL id is reused. */
    public record Surface(Object target, int framebuffer, int width, int height, boolean fullscreen, long revision) {
        public boolean matches(Surface other) {
            return other!=null&&target==other.target&&framebuffer==other.framebuffer
                    &&width==other.width&&height==other.height&&fullscreen==other.fullscreen&&revision==other.revision;
        }
    }

    /** Every auxiliary render uses game-sized world space so fullscreen entity passes line up. */
    public static Size worldTarget(int worldWidth, int worldHeight) {
        return new Size(Math.max(1, worldWidth), Math.max(1, worldHeight));
    }

    /** Crop about the optical axis, then scale to the output budget without stretching. */
    public static Readback readback(int sourceWidth, int sourceHeight, int maxWidth, int maxHeight,
                                    double zoom, boolean portrait) {
        if (sourceWidth < 1 || sourceHeight < 1 || maxWidth < 1 || maxHeight < 1)
            throw new IllegalArgumentException("Positive camera dimensions required");
        int basisWidth = sourceWidth;
        int basisHeight = sourceHeight;
        if (portrait) {
            double aspect = (double) maxWidth / maxHeight;
            if ((double) basisWidth / basisHeight > aspect) {
                basisWidth = Math.max(1, (int) Math.round(basisHeight * aspect));
            } else {
                basisHeight = Math.max(1, (int) Math.round(basisWidth / aspect));
            }
        }
        double ratio = Math.min(1, Math.min((double) maxWidth / basisWidth, (double) maxHeight / basisHeight));
        var output = new Size(Math.max(1, (int) (basisWidth * ratio)), Math.max(1, (int) (basisHeight * ratio)));
        zoom = Double.isFinite(zoom) ? Math.max(1d, zoom) : 1d;
        int cropWidth = Math.max(1, (int) (basisWidth / zoom));
        int cropHeight = Math.max(1, (int) (basisHeight / zoom));
        return new Readback((sourceWidth - cropWidth) / 2, (sourceHeight - cropHeight) / 2,
                cropWidth, cropHeight, output);
    }
}
