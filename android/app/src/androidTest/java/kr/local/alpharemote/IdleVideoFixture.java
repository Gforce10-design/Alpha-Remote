package kr.local.alpharemote;

import android.app.Instrumentation;
import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only a solid test pattern on a private display. No mirroring, capture grant, storage or network. */
final class IdleVideoFixture {
    private static final long NONE=-1;
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private int total,keys;
    private LiveFrameSource source;
    private volatile boolean sourceFailure;
    private long last;
    private long scan(MediaCodec c,int wait,boolean returnOnKey) {
        long start=SystemClock.elapsedRealtime();
        do {
            int i=c.dequeueOutputBuffer(info,12000);
            if(i<0)continue;
            boolean content=info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0;
            boolean key=content && (info.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
            c.releaseOutputBuffer(i,false);
            if(content){total++;last=SystemClock.elapsedRealtime();}
            if(key){keys++;if(returnOnKey)return SystemClock.elapsedRealtime()-start;}
        } while(SystemClock.elapsedRealtime()-start<wait);
        return NONE;
    }
    static void note(Instrumentation test,String msg) {
        Bundle out=new Bundle();out.putString("fixture",msg);test.sendStatus(4,out);
    }
    static String run(Instrumentation test,String mode)throws Exception {
        return new IdleVideoFixture().check(test,mode);
    }
    private String check(Instrumentation test,String mode)throws Exception {
        boolean standby=mode.equals("standby");
        if (!mode.equals("portrait") && !mode.equals("landscape") && !standby)
            throw new IllegalArgumentException("choose portrait, landscape or standby");
        AtomicBoolean connected=new AtomicBoolean(!standby);
        boolean portrait=mode.equals("portrait");
        int width=portrait ? 880 : 1920;
        int height=portrait ? 1920 : 1200;
        Context ctx=test.getTargetContext();
        MediaFormat f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,width,height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE,Math.max(2000000,width*height*4));
        f.setInteger(MediaFormat.KEY_FRAME_RATE,60);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
        f.setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
        MediaCodec c=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        Presentation[] screen=new Presentation[1];
        View[] pattern=new View[1];
        Surface surface=null;
        VirtualDisplay output=null;
        try {
            c.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface=c.createInputSurface();c.start();
            output=ctx.getSystemService(DisplayManager.class).createVirtualDisplay("Alpha synthetic pattern",
                width,height,160,null,DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY|DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
            if(output==null) throw new AssertionError("display unavailable");
            final var display=output.getDisplay();
            test.runOnMainSync(()->{
                var p=new Presentation(ctx,display);
                var v=new View(p.getContext());v.setBackgroundColor(0xff154979);
                pattern[0]=v;
                p.setContentView(v);
                p.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                p.show();screen[0]=p;
            });
            final var input=surface;
            var main=new android.os.Handler(android.os.Looper.getMainLooper());
            final var screenOutput=output;
            test.runOnMainSync(()->{
                source=new LiveFrameSource(main,screenOutput,c,input,connected::get,()->sourceFailure=true);
                source.poll(true);
            });
            if (standby) {
                for(int trial=1;trial<=4;trial++) {
                    connected.set(false);
                    test.runOnMainSync(()->source.poll(false));
                    scan(c,240,false);
                    int idleAt=total;
                    repaint(test,pattern[0],c,14);
                    note(test,"standby trial="+trial+" unobservedFrames="+(total-idleAt));
                    if(total!=idleAt)throw new AssertionError("unobserved screen sent to encoder");
                    connected.set(true);
                    test.runOnMainSync(()->source.poll(true));
                    long sync=scan(c,950,true);
                    if(sync==NONE||sourceFailure)throw new AssertionError("missing live frame after standby");
                    test.runOnMainSync(()->{source.output();source.poll(false);});
                    int liveAt=total;
                    repaint(test,pattern[0],c,7);
                    if(total-liveAt<3)throw new AssertionError("live picture did not move");
                    note(test,"resume trial="+trial+" syncMs="+sync+" activeFrames="+(total-liveAt));
                    // Drop the viewer between a static refresh and the delayed reattach.
                    scan(c,280,false);
                    test.runOnMainSync(()->{source.poll(true);connected.set(false);});
                    scan(c,240,false);
                    if(sourceFailure)throw new AssertionError("standby transition failed");
                }
                return "PASS - four idle periods without encoding, four live resumes";
            }
            scan(c,2200,false);
            long quiet=SystemClock.elapsedRealtime()-last;
            note(test,"warm="+total+" keys="+keys+" quiet="+quiet);
            if (keys==0 || quiet<300) throw new AssertionError("requires static synthetic output");

            // Confirm that sync requests alone cannot substitute for display input.
            int before=total;
            Bundle normal=new Bundle();normal.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
            c.setParameters(normal);
            scan(c,310,false);
            note(test,"idle before repair frames="+(total-before));
            int loops=4;
            for (int k=0;k<loops;k++) {
                long at=SystemClock.elapsedRealtime();
                test.runOnMainSync(()->source.poll(true));
                long first=scan(c,850,true);
                if (sourceFailure) throw new AssertionError("capture error");
                if(first==NONE) throw new AssertionError("no fresh keyframe on a static screen");
                note(test,"new display frame "+width+"x"+height+" attempt="+(k+1)+" delayMs="+(SystemClock.elapsedRealtime()-at));
                test.runOnMainSync(()->{source.output();source.poll(false);});
                scan(c,1100,false);
            }
            test.runOnMainSync(()->{source.poll(true);source.close();});
            int atClose=total;
            scan(c,330,false);
            if (sourceFailure || total!=atClose) throw new AssertionError("stale reattach after closing");
            return "PASS - four idle joins and cancellation before reattach";
        } finally {
            if(source!=null)test.runOnMainSync(source::close);
            if(screen[0]!=null)test.runOnMainSync(screen[0]::dismiss);
            if(output!=null)output.release();
            if(surface!=null)surface.release();
            c.release();
        }
    }
    private void repaint(Instrumentation test,View view,MediaCodec c,int count) {
        for(int n=0;n<count;n++){
            int color=(n%2==0)?0xff129860:0xff154979;
            test.runOnMainSync(()->view.setBackgroundColor(color));
            scan(c,75,false);
        }
    }
}
