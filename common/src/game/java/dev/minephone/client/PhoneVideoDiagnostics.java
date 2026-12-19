package dev.minephone.client;

import com.mojang.logging.LogUtils;

/** Opt-in throughput diagnostics; never logs game frames, peer names or phone numbers. */
final class PhoneVideoDiagnostics {
    static final boolean ENABLED=Boolean.getBoolean("smartphone.videoDiagnostics");
    static final Counter VIEWFINDER=new Counter("viewfinder");
    static final Counter REMOTE=new Counter("remote upload");
    static final Counter SENT=new Counter("send");
    private static boolean reportedCopyError;
    private PhoneVideoDiagnostics(){}

    static void copyError(RuntimeException failure){
        if(!ENABLED||reportedCopyError)return;
        reportedCopyError=true;
        LogUtils.getLogger().warn("SmartPhone GPU viewfinder copy failed",failure);
    }

    static final class Counter {
        private final String label;
        private long since,last;
        private int frames;
        Counter(String label){this.label=label;}
        void frame(int width,int height){
            if(!ENABLED)return;
            long now=System.nanoTime();
            if(since==0||now-last>1_500_000_000L){since=now;frames=0;}
            last=now;frames++;
            long elapsed=now-since;
            if(elapsed>=1_000_000_000L){
                double fps=(frames-1)*(1_000_000_000d/elapsed);
                LogUtils.getLogger().info("SmartPhone video {}: {}x{}, {} FPS",label,width,height,Math.round(fps*10)/10d);
                since=now;frames=1;
            }
        }
    }
}
