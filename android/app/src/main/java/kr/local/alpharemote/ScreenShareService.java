package kr.local.alpharemote;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.SystemClock;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Display;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** No background start or restart. Each run needs an interactive projection grant. */
public final class ScreenShareService extends Service {
    private static final String CHANNEL = "alpha-screen-share";
    private static byte[] pending;
    private static boolean requestedTouch;
    static volatile boolean running, controlling;
    private final AtomicBoolean closing = new AtomicBoolean();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread videoThread = new HandlerThread("Alpha video");
    private Handler video;
    private MediaProjection projection;
    private VirtualDisplay output;
    private MediaCodec encoder;
    private LiveFrameSource liveSource;
    private Surface surface;
    private int width,height,rawW,rawH,density;
    private byte[] config;

    static synchronized boolean stage(byte[] value,boolean touch) {
        if (running || pending!=null || StandbyService.running()) return false;
        pending=value;requestedTouch=touch;return true;
    }
    static synchronized boolean hasPending() {return pending!=null;}
    static synchronized void cancelPending() {
        if (pending!=null) Arrays.fill(pending,(byte)0);
        pending=null;requestedTouch=false;
    }
    @Override public IBinder onBind(Intent intent) {return null;}
    @Override public void onCreate() {
        super.onCreate();
        videoThread.start();
        video=new Handler(videoThread.getLooper());
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,getString(R.string.share_title),NotificationManager.IMPORTANCE_DEFAULT));
    }
    private Notification notification(boolean connected) {
        PendingIntent end=PendingIntent.getService(this,2,new Intent(this,ScreenShareService.class)
            .setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent show=PendingIntent.getActivity(this,1,new Intent(this,ShareActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.app_icon)
            .setContentTitle(getString(R.string.share_title))
            .setContentText(getString(connected ?
                (controlling ? R.string.notice_control : R.string.notice_share) :
                (controlling ? R.string.notice_wait_control : R.string.notice_wait_view)))
            .setOnlyAlertOnce(true).setContentIntent(show).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,getString(R.string.stop_share),end).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if (intent==null || "stop".equals(intent.getAction())) {stopSelf();return START_NOT_STICKY;}
        Intent consent=Build.VERSION.SDK_INT>=33 ? intent.getParcelableExtra("capture",Intent.class) : intent.getParcelableExtra("capture");
        byte[] verifier;
        synchronized (ScreenShareService.class) {
            if (running) return START_NOT_STICKY;
            if (pending==null||consent==null){cancelPending();stopSelf();return START_NOT_STICKY;}
            verifier=pending;
            pending=null;
            RemoteTouch.clearPress();
            controlling=requestedTouch && RemoteTouch.available();
            requestedTouch=false;
            running=true;
        }
        try {
            if (Build.VERSION.SDK_INT>=29)
                startForeground(2026,notification(false),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(2026,notification(false));
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,consent);
            if (projection==null) throw new IllegalStateException();
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop(){stopSelf();}
                @Override public void onCapturedContentResize(int w,int h){
                    if (output!=null && (w!=rawW||h!=rawH)) resize(w,h);
                }
            },video);
            density=getResources().getDisplayMetrics().densityDpi;
            video.post(() -> {
                try {
                    Point p=size();
                    ShareEngine.identity(DeviceLabels.local(this).getBytes(StandardCharsets.UTF_8),DeviceLabels.tablet(this));
                    ShareEngine.pairVPN(HostDiscovery.activeVPN(this));
                    if (closing.get()||!ShareEngine.beginVerified(verifier,p.x,p.y,controlling)) {stopSelf();return;}
                    resize(p.x,p.y);
                    main.post(check);
                } finally {Arrays.fill(verifier,(byte)0);}
            });
        } catch (RuntimeException e) {Arrays.fill(verifier,(byte)0);stopSelf();}
        return START_NOT_STICKY;
    }
    @SuppressWarnings("deprecation")
    private Point size() {
        Point point=new Point();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(point);
        return point;
    }
    private final Runnable check=new Runnable() {
        private int ticks;
        private long nextVideoCheck;
        private boolean hadViewer;
        @Override public void run(){
            if (closing.get())return;
            if (!getSystemService(PowerManager.class).isInteractive() ||
                    getSystemService(KeyguardManager.class).isDeviceLocked()) { stopSelf();return; }
            if (Build.VERSION.SDK_INT<34 && ticks++%12==0) {
                Point screen=size();
                video.post(() -> {
                    if (screen.x!=rawW || screen.y!=rawH) resize(screen.x,screen.y);
                });
            }
            // Feedback does not depend on whether the user enabled touch.
            // Check from the capture thread, separately from the input queue.
            long now=SystemClock.elapsedRealtime();
            boolean connected=ShareEngine.viewerActive();
            if (connected!=hadViewer) {
                if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED) {stopSelf();return;}
                try {
                    getSystemService(NotificationManager.class).notify(2026,notification(connected));
                } catch (SecurityException denied) {stopSelf();return;}
            }
            if (connected!=hadViewer || now>=nextVideoCheck) {
                // Also reconcile a brief connection that came and went while
                // an orientation change was rebuilding the video pipeline.
                nextVideoCheck=now+(connected?100:500);
                video.post(()->{
                    if (!closing.get() && liveSource!=null) liveSource.poll(ShareEngine.needsKeyframe());
                });
            }
            if (controlling) {
                if (!RemoteTouch.available()){stopSelf();return;}
                if (connected) {
                    byte[] actions=ShareEngine.actions();
                    if (actions!=null) RemoteTouch.deliver(actions);
                    RemoteTouch.checkHeldInput();
                } else if (hadViewer) RemoteTouch.clearPress();
            }
            hadViewer=connected;
            main.postDelayed(this,controlling && connected?16:100);
        }
    };
    private void resize(int w,int h){
        if (w<2||h<2||closing.get()) return;
        rawW=w;rawH=h;
        Point screen=size();
        if (controlling && (Math.abs(w-screen.x)>4||Math.abs(h-screen.y)>4)) {
            // App-only capture does not have the screen's coordinate space.
            stopSelf();return;
        }
        double scale=Math.min(1,1920.0/Math.max(w,h));
        width=Math.max(16,(int)(w*scale)/16*16);
        height=Math.max(16,(int)(h*scale)/16*16);
        ShareEngine.videoSize(width,height);
        try {
            if (output!=null) output.setSurface(null);
            releaseEncoder();
            MediaFormat fmt=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,width,height);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE,Math.max(2000000,width*height*4));
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE,60);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            fmt.setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            if (Build.VERSION.SDK_INT>=29) fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
            encoder=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.setCallback(new MediaCodec.Callback() {
                @Override public void onError(MediaCodec c,MediaCodec.CodecException error){if(c==encoder)stopSelf();}
                @Override public void onInputBufferAvailable(MediaCodec c,int i){}
                @Override public void onOutputFormatChanged(MediaCodec c,MediaFormat format){}
                @Override public void onOutputBufferAvailable(MediaCodec c,int i,MediaCodec.BufferInfo info) {
                    if (c!=encoder) return;
                    try {
                        if (info.size==0||closing.get()) return;
                        ByteBuffer buf=c.getOutputBuffer(i);
                        if (buf==null) return;
                        buf.position(info.offset);
                        buf.limit(info.offset+info.size);
                        if ((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0) {
                            config=new byte[info.size];buf.get(config);return;
                        }
                        if (liveSource==null || !liveSource.acceptsOutput()) return;
                        liveSource.output();
                        boolean sync=(info.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
                        int prefix=sync&&config!=null?config.length:0;
                        byte[] bytes=new byte[prefix+info.size];
                        if (prefix>0) System.arraycopy(config,0,bytes,0,prefix);
                        buf.get(bytes,prefix,info.size);
                        ShareEngine.frame(bytes,width,height,sync);
                    } finally {c.releaseOutputBuffer(i,false);}
                }
            },video);
            encoder.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface=encoder.createInputSurface();
            encoder.start();
            if (output==null) {
                output=projection.createVirtualDisplay("Alpha Remote",width,height,density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,video);
                if (output==null) throw new IllegalStateException();
            } else {
                output.resize(width,height,density);
            }
            liveSource=new LiveFrameSource(video,output,encoder,surface,
                ()->!closing.get() && ShareEngine.viewerActive(),this::stopSelf);
            liveSource.poll(ShareEngine.needsKeyframe());
        } catch (Exception failed) {stopSelf();}
    }
    private void releaseEncoder(){
        if (liveSource!=null) {liveSource.close();liveSource=null;}
        if (encoder!=null){
            MediaCodec old=encoder;encoder=null;
            try {old.stop();} catch (IllegalStateException ignored){}
            old.release();
        }
        if (surface!=null){surface.release();surface=null;}
        config=null;
    }
    @Override public void onDestroy(){
        controlling=false;
        RemoteTouch.clearPress();
        closing.set(true);
        main.removeCallbacks(check);
        cancelPending();
        video.post(() -> {
            if(output!=null){output.release();output=null;}
            releaseEncoder();
            if(projection!=null){projection.stop();projection=null;}
            ShareEngine.stop();
            running=false;
            videoThread.quitSafely();
        });
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
