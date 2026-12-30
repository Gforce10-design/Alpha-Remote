package kr.local.alpharemote;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import static kr.local.alpharemote.StandbyPolicy.*;

/**
 * System-bound, explicitly enabled remote assistance for the owner's devices.
 * No boot receiver or general-purpose remote invocation. The accessibility
 * switch alone does not opt the device into remote access.
 */
public final class StandbyService extends AccessibilityService {
    private static final String PREFS="alpha-standby", ACTIVE="owner-enabled";
    private static final int NOTICE=2060;
    private static final String CHANNEL="alpha-remote-standby";
    private static volatile StandbyService current;
    private static volatile int status=R.string.standby_starting;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable poll=this::check;
    private final StandbyEncoder encoder=new StandbyEncoder(ShareEngine::frame);
    private HandlerThread worker;
    private Handler video;
    private volatile boolean enabled,serving,streaming;
    private volatile long generation;
    private volatile long viewer;
    private volatile int blocked=PAUSED;
    private boolean starting,pending;
    private int errors,posted;
    private long nextSample,nextCheck,nextStart,requestAt;
    private String vpn="",boundVPN="";
    private int lastWidth,lastHeight;
    private final BroadcastReceiver displayState=new BroadcastReceiver(){
        @Override public void onReceive(Context ctx,Intent intent) {
            if(!enabled)return;
            if(Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) pause(SCREEN_OFF);
            nextCheck=0;main.removeCallbacks(poll);main.post(poll);
        }
    };
    static boolean supported(){return Build.VERSION.SDK_INT>=30;}
    static boolean available(){return current!=null;}
    static boolean running(){StandbyService s=current;return s!=null && s.enabled;}
    static boolean requested(Context c){
        return supported() && c.getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(ACTIVE,false);
    }
    static int stateLabel(){return status;}
    static boolean permitsTouch() {
        StandbyService s=current;
        return s!=null && s.streaming && s.unlocked() && s.blocked==READY;
    }
    static boolean notifications(Context c){
        if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=PackageManager.PERMISSION_GRANTED)return false;
        NotificationManager m=c.getSystemService(NotificationManager.class);
        NotificationChannel ch=m.getNotificationChannel(CHANNEL);
        return m.areNotificationsEnabled() && (ch==null || ch.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    static boolean registered(Context c) {
        File state=new File(c.getNoBackupFilesDir(),"alpha-node/tailscaled.state");
        return state.isFile() && state.length()>0;
    }
    // Invoked only by the affirmative action in the local disclosure dialog.
    static boolean enable(Context c) {
        StandbyService s=current;
        if (s==null || s.enabled || ScreenShareService.running || ScreenShareService.hasPending() ||
            !s.unlocked() || !RemoteTouch.available() || !notifications(c) || !registered(c) ||
            HostDiscovery.activeVPN(c).isEmpty() || !new HostPasswordStore(c).configured())return false;
        if(!c.getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(ACTIVE,true).commit())return false;
        s.arm();
        return s.enabled;
    }
    @SuppressLint("ApplySharedPref") // Stop must be on disk before a service restart.
    static void stop(Context c) {
        c.getSharedPreferences(PREFS,MODE_PRIVATE).edit().remove(ACTIVE).commit();
        StandbyService s=current;
        if(s!=null)s.halt();
        c.getSystemService(NotificationManager.class).cancel(NOTICE);
    }
    @Override protected void onServiceConnected(){
        current=this;
        IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(displayState,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(displayState,filter);
        if(requested(this))arm();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // No event text, titles, content descriptions or accessibility nodes.
        if(event.getEventType()==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            RemoteTouch.foreground(event);
        if(event.getEventType()==AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
                (event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED)!=0)
            RemoteTouch.windowRemoved(event.getWindowId());
    }
    static boolean samePopup(TouchTarget target,int x,int y,boolean ongoing) {
        StandbyService s=current;
        if(s==null || target.lastApp()<0 || !s.unlocked() || !RemoteTouch.controlEnabled() ||
                !ShareEngine.viewerActive())return false;
        var windows=s.areas();
        int dp=Math.max(1,Math.round(s.getResources().getDisplayMetrics().density));
        return WindowAreas.confirmed(windows,target,dp,x,y,ongoing) ||
            WindowAreas.samePopup(windows,target.lastApp(),target.systemEvent(),dp,x,y,ongoing);
    }
    static PopupPlan.Box popup(TouchTarget target,int dp){
        StandbyService s=current;
        if(s==null || target.eligibleWindow()<0 || !s.unlocked() || !RemoteTouch.controlEnabled() ||
                !ShareEngine.viewerActive() || SharingWindow.front()!=null)return null;
        return WindowAreas.popup(s.areas(),target,dp);
    }
    static boolean settling(TouchTarget target,int id){
        StandbyService s=current;
        return s!=null && s.unlocked() && RemoteTouch.controlEnabled() && ShareEngine.viewerActive() &&
            WindowAreas.settling(s.areas(),target,id,Math.max(1,Math.round(s.getResources().getDisplayMetrics().density)));
    }
    private java.util.List<WindowAreas.Area> areas(){
        try {
            var list=new ArrayList<WindowAreas.Area>();
            Rect r=new Rect();
            for(AccessibilityWindowInfo w:getWindows()) {
                if(Build.VERSION.SDK_INT>=33 && w.getDisplayId()!=Display.DEFAULT_DISPLAY)continue;
                w.getBoundsInScreen(r);
                list.add(new WindowAreas.Area(w.getId(),w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION,
                    w.isActive(),w.isFocused(),w.getLayer(),r.left,r.top,r.right,r.bottom));
            }
            return list;
        }catch(RuntimeException unavailable){return java.util.List.of();}
    }
    @Override public void onInterrupt(){if(enabled){pause(PAUSED);RemoteTouch.clearPress();}}
    @Override public void onDestroy(){
        if(current==this)current=null;
        halt();
        try {unregisterReceiver(displayState);} catch(IllegalArgumentException ignored){}
        super.onDestroy();
    }
    private void arm(){
        if(enabled || !requested(this) || ScreenShareService.running || ScreenShareService.hasPending())return;
        if(!notifications(this) || !new HostPasswordStore(this).configured() || !registered(this)){
            stop(this);status=R.string.standby_fail;return;
        }
        enabled=true; serving=false;streaming=false;starting=false;
        generation++;errors=posted=0;nextCheck=nextSample=nextStart=0;
        blocked=PAUSED;vpn=boundVPN="";
        worker=new HandlerThread("Alpha standby video");worker.start();
        video=new Handler(worker.getLooper());
        if(!publish(R.string.standby_starting))return;
        main.post(poll);
    }
    private void halt(){
        if(!enabled)return;
        enabled=false;generation++;main.removeCallbacks(poll);
        pause(PAUSED);
        serving=false;pending=false;
        ShareEngine.work.execute(ShareEngine::stop);
        HandlerThread old=worker;
        if(video!=null)video.post(()->{encoder.close();old.quitSafely();});
        video=null;worker=null;
        getSystemService(NotificationManager.class).cancel(NOTICE);
    }
    private boolean visible() {
        if(!notifications(this))return false;
        for(var item:getSystemService(NotificationManager.class).getActiveNotifications())
            if(item.getId()==NOTICE)return true;
        return false;
    }
    private boolean publish(int label) {
        if(!enabled)return false;
        status=label;
        if(posted==label)return true;
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,getString(R.string.standby_header),
                NotificationManager.IMPORTANCE_LOW));
        if(!notifications(this)){stop(this);return false;}
        PendingIntent off=PendingIntent.getBroadcast(this,2061,new Intent(this,EndStandby.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open=PendingIntent.getActivity(this,2062,new Intent(this,ShareActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.app_icon)
                .setOngoing(true).setOnlyAlertOnce(true).setContentTitle(getString(R.string.standby_notification))
                .setContentText(getString(label)).setContentIntent(open).setDeleteIntent(off)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null,getString(R.string.standby_end),off).build()).build();
        try {manager.notify(NOTICE,n);posted=label;return true;}
        catch(SecurityException failure){stop(this);return false;}
    }
    private boolean unlocked() {
        var k=getSystemService(KeyguardManager.class);
        return !k.isKeyguardLocked() && !k.isDeviceLocked() && getSystemService(PowerManager.class).isInteractive();
    }
    private void endVideo(){
        if(!streaming)return;
        streaming=false;generation++;pending=false;errors=0;viewer=0;
        RemoteTouch.clearPress();
        if(video!=null)video.post(encoder::close);
    }
    private void pause(int reason) {
        endVideo();
        if(serving && (blocked!=reason || reason==PAUSED))ShareEngine.standbyState(reason);
        blocked=reason;
    }
    @SuppressWarnings("deprecation")
    private Point pixels() {
        Point p=new Point();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        return p;
    }
    private void tryStart(long now) {
        if(starting || now<nextStart)return;
        starting=true;
        final long epoch=generation;
        final String local=vpn;
        final Point p=pixels();
        final Point frame=StandbyEncoder.size(p.x,p.y);
        ShareEngine.work.execute(()->{
            if(!enabled || generation!=epoch)return;
            int result=0;
            byte[] record=null;
            try {
                String phase=ShareEngine.phase();
                if(phase.equals("off")) {
                    ShareEngine.prepare(getNoBackupFilesDir().getAbsolutePath()+"/alpha-node");
                } else if(phase.equals("ready")) {
                    ShareEngine.identity(DeviceLabels.local(this).getBytes(StandardCharsets.UTF_8),DeviceLabels.tablet(this));
                    ShareEngine.pairVPN(local);
                    record=new HostPasswordStore(this).load();
                    if(enabled && generation==epoch && unlocked() && local.equals(HostDiscovery.activeVPN(this))) {
                        result=ShareEngine.beginStandby(record,frame.x,frame.y)?1:-1;
                    }
                } else if(phase.equals("login") || phase.equals("cert-limit"))result=-2;
                else if(!phase.equals("starting") && !phase.equals("certifying"))result=-1;
            } catch(Exception ignored){result=-1;}
            finally {HostPasswordEditor.wipe(record);}
            int outcome=result;
            main.post(()->{
                if(!enabled || generation!=epoch)return;
                starting=false;
                if(outcome==1){
                    serving=true;boundVPN=local;blocked=PAUSED;
                    lastWidth=p.x;lastHeight=p.y;
                    main.removeCallbacks(poll);main.post(poll);
                } else if(outcome==-2){
                    stop(this);status=R.string.standby_link;
                } else if(outcome<0){
                    ShareEngine.work.execute(ShareEngine::stop);
                    nextStart=SystemClock.elapsedRealtime()+30000;
                    publish(R.string.standby_retry);
                }
            });
        });
    }
    private void check(){
        if(!enabled || current!=this)return;
        long now=SystemClock.elapsedRealtime();
        if(now>=nextCheck){
            if(nextCheck!=0 && !visible()){stop(this);return;}
            nextCheck=now+1000;
            vpn=HostDiscovery.activeVPN(this);
        }
        var k=getSystemService(KeyguardManager.class);
        int state=availability(enabled,true,k.isDeviceLocked()||k.isKeyguardLocked(),
                getSystemService(PowerManager.class).isInteractive(),RemoteTouch.available(),!vpn.isEmpty());
        if(serving && !vpn.isEmpty() && !vpn.equals(boundVPN)) {
            pause(NO_VPN);serving=false;boundVPN="";
            ShareEngine.work.execute(ShareEngine::stop);
        }
        if(state!=READY){
            pause(state);
            publish(switch(state){
                case LOCKED -> R.string.standby_locked;
                case SCREEN_OFF -> R.string.standby_sleep;
                case NO_TOUCH -> R.string.standby_access;
                default -> R.string.standby_vpn;
            });
        } else if(!serving){
            if(now>=nextStart){publish(R.string.standby_starting);if(enabled)tryStart(now);}
        } else {
            if(blocked!=READY){ShareEngine.standbyState(READY);blocked=READY;}
            long connectedViewer=ShareEngine.standbyViewer();
            if(streaming && connectedViewer!=viewer)endVideo();
            if(connectedViewer==0){
                endVideo();
                publish(R.string.standby_ready);
            } else {
                if(!streaming){
                    if(!publish(R.string.standby_live))return;
                    viewer=connectedViewer;streaming=true;generation++;pending=false;nextSample=0;
                }
                Point p=pixels();
                if(lastWidth!=p.x || lastHeight!=p.y){
                    lastWidth=p.x;lastHeight=p.y;endVideo();
                    Point frame=StandbyEncoder.size(p.x,p.y);
                    ShareEngine.videoSize(frame.x,frame.y);
                } else {
                    if(pending && now-requestAt>4000){stop(this);status=R.string.standby_fail;return;}
                    if(Build.VERSION.SDK_INT>=30 && capture(blocked,true,pending,now,nextSample))sample(now,p);
                    if(streaming){
                        byte[] actions=ShareEngine.actions();
                        if(actions!=null)RemoteTouch.deliver(actions);
                        RemoteTouch.checkHeldInput();
                    }
                }
            }
        }
        if(enabled)main.postDelayed(poll,streaming?16:serving?125:650);
    }
    private boolean active(long epoch) {
        return enabled && current==this && streaming && generation==epoch && blocked==READY &&
                unlocked() && RemoteTouch.available() && viewer!=0 && viewer==ShareEngine.standbyViewer();
    }
    private void done(long epoch,boolean ok){
        if(!streaming || generation!=epoch)return;
        pending=false;
        if(ok)errors=0;
        else if(++errors>=4){stop(this);status=R.string.standby_fail;}
    }
    @androidx.annotation.RequiresApi(30)
    private void sample(long now,Point expected){
        long epoch=generation;
        if(!visible()){stop(this);return;}
        if(!active(epoch)){endVideo();return;}
        pending=true;requestAt=now;nextSample=now+SAMPLE_MS;
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback() {
                @Override public void onFailure(int code){
                    if(code==ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)nextSample=SystemClock.elapsedRealtime()+SAMPLE_MS;
                    done(epoch,false);
                }
                @Override public void onSuccess(ScreenshotResult result){
                    HardwareBuffer buffer=result.getHardwareBuffer();
                    if(!active(epoch) || buffer.getWidth()!=expected.x || buffer.getHeight()!=expected.y ||
                            video==null || !video.post(()->encode(epoch,buffer,result))){
                        buffer.close();done(epoch,false);
                    }
                }
            });
        } catch(RuntimeException denied){done(epoch,false);}
    }
    @androidx.annotation.RequiresApi(30)
    private void encode(long epoch,HardwareBuffer buffer,ScreenshotResult result){
        boolean sent=false;
        Bitmap picture=null;
        try {
            if(active(epoch)) {
                picture=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                if(picture!=null)sent=encoder.submit(picture,()->active(epoch),ShareEngine.needsKeyframe());
            }
        } catch(Exception failed){encoder.close();}
        finally {
            if(picture!=null)picture.recycle();
            buffer.close();
            boolean ok=sent;main.post(()->done(epoch,ok));
        }
    }
}
