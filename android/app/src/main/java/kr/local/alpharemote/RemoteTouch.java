package kr.local.alpharemote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.graphics.Path;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** Explicit remote assistance. This service does not read window content or notifications. */
public final class RemoteTouch extends AccessibilityService {
    private static volatile RemoteTouch instance;
    private final TouchTarget target = new TouchTarget();
    private final ShareWindowTap windowTap=new ShareWindowTap();
    private final DragStream touch=new DragStream(this::submit);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final PopupMotion popup=new PopupMotion(new PopupMotion.Driver(){
        @Override public boolean swipe(PopupPlan.Swipe path,Consumer<Boolean> complete) {
            if (!controlEnabled() || !ShareEngine.viewerActive() || SharingWindow.front()!=null ||
                    getSystemService(KeyguardManager.class).isKeyguardLocked())return false;
            Path stroke=new Path();
            stroke.moveTo(path.x(),path.y());
            stroke.lineTo(path.endX(),path.endY());
            try {
                GestureDescription gesture=new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(stroke,0,440)).build();
                return dispatchGesture(gesture,new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g){complete.accept(true);}
                    @Override public void onCancelled(GestureDescription g){complete.accept(false);}
                },main);
            }catch(IllegalArgumentException|IllegalStateException unavailable){return false;}
        }
        @Override public void after(long millis,Runnable action){main.postDelayed(action,millis);}
        @Override public void result(int message){notice(message);}
        @Override public boolean settling(int id){return StandbyService.settling(target,id);}
    });
    private GestureDescription.StrokeDescription previous;
    private long lastNotice;
    private int lastReason;
    private int width,height;
    private PopupPlan.Box pinned;
    private long pinnedAt,pinnedViewer;
    private final Runnable forgetPin=()->pinned=null;
    private void checkPopupFocus(){
        if(pinned!=null && pinned.id()!=target.eligibleWindow() && pinned.id()!=target.previousWindow())pinned=null;
        popup.focus(target);
    }
    static boolean controlEnabled() {
        return (ScreenShareService.running && ScreenShareService.controlling) ||
                (android.os.Build.VERSION.SDK_INT>=30 && StandbyService.permitsTouch());
    }
    private boolean safePopup(int x,int y,boolean ongoing) {
        return android.os.Build.VERSION.SDK_INT>=30 && StandbyService.samePopup(target,x,y,ongoing);
    }
    static void windowRemoved(int id) {
        if(instance!=null){
            instance.target.removed(id);
            instance.checkPopupFocus();
        }
    }
    static void clearPress() {
        if (instance!=null) instance.cancelPress();
    }
    private void cancelPress() {
        target.forget();
        pinned=null;
        main.removeCallbacks(forgetPin);
        popup.cancel();
        touch.cancel();
        windowTap.reset();
    }
    static void protectSharingWindow() {
        if (instance!=null) instance.target.block();
        clearPress();
    }
    static void checkHeldInput() {
        RemoteTouch r=instance;
        if (r!=null && r.touch.active()) {
            r.touch.tick(SystemClock.uptimeMillis(),controlEnabled() && ShareEngine.viewerActive());
        }
    }
    @Override protected void onServiceConnected(){instance=this;}
    @Override public void onDestroy(){
        cancelPress();
        if(instance==this)instance=null;
        super.onDestroy();
    }
    @Override public void onInterrupt(){target.block();cancelPress();}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        // The optional, separately enabled window service supplies the
        // same state event with its window ID. Do not apply it twice.
        if(android.os.Build.VERSION.SDK_INT>=30 && StandbyService.available())return;
        foreground(event);
    }
    static void foreground(AccessibilityEvent event) {
        RemoteTouch r=instance;
        if(r!=null)r.windowEvent(event);
    }
    private void windowEvent(AccessibilityEvent event){
        if (event.getEventType()!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        if (target.window(String.valueOf(event.getPackageName()),event.getWindowId(),getPackageName())) {
            checkPopupFocus();
            windowTap.reset();
            if (safePopup(0,0,true)) return;
            // A window may gain focus as the first part of its own drag.
            // Only a continued stroke may survive a change to a regular app.
            if (!target.canTouch(false) || !touch.tracking()) touch.cancel();
        }
    }
    static boolean available(){return instance!=null;}
    static void deliver(byte[] data) {
        RemoteTouch receiver=instance;
        if (receiver==null || !controlEnabled() ||
                receiver.getSystemService(KeyguardManager.class).isDeviceLocked()) {clearPress(); return;}
        try {
            JSONArray list=new JSONArray(new String(data, StandardCharsets.UTF_8));
            for(int i=0;i<list.length();i++)receiver.input(list.getJSONObject(i));
        } catch (Exception ignored) {clearPress();}
    }
    private void notice(int reason) {
        if (this!=instance || !controlEnabled()) return;
        long now=SystemClock.uptimeMillis();
        if (lastReason==reason && now-lastNotice<(reason>=4?160:1600)) return;
        lastNotice=now;lastReason=reason;
        ShareEngine.inputNotice(reason);
    }
    private void pinPopup() {
        if(popup.active())return;
        pinned=null;
        main.removeCallbacks(forgetPin);
        if(android.os.Build.VERSION.SDK_INT>=30 && !touch.active()){
            int dp=Math.max(1,Math.round(getResources().getDisplayMetrics().density));
            pinned=StandbyService.popup(target,dp);
        }
        if(pinned==null){notice(PopupMotion.UNAVAILABLE);return;}
        pinnedAt=SystemClock.uptimeMillis();
        pinnedViewer=ShareEngine.standbyViewer();
        main.postDelayed(forgetPin,8000);
    }
    @androidx.annotation.RequiresApi(30)
    private PopupPlan.Edges systemEdges(Display display,int dp){
        try{
            var context=createDisplayContext(display).createWindowContext(
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,null);
            var view=context.getSystemService(android.view.WindowManager.class).getMaximumWindowMetrics();
            var i=view.getWindowInsets().getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemGestures()|android.view.WindowInsets.Type.systemBars()|
                android.view.WindowInsets.Type.displayCutout());
            return new PopupPlan.Edges(i.left,i.top,i.right,i.bottom);
        }catch(RuntimeException unavailable){
            return new PopupPlan.Edges(30*dp,28*dp,30*dp,48*dp);
        }
    }
    @SuppressWarnings("deprecation")
    private void positionPopup(double x,double y,boolean resize) {
        if (popup.active())return;
        PopupPlan.Box start=pinned;
        pinned=null;
        main.removeCallbacks(forgetPin);
        if (start==null || SystemClock.uptimeMillis()-pinnedAt>8000 ||
                pinnedViewer!=ShareEngine.standbyViewer()) {notice(PopupMotion.INTERRUPTED);return;}
        if (android.os.Build.VERSION.SDK_INT<30 || !StandbyService.available() ||
                !Double.isFinite(x) || !Double.isFinite(y) || Math.abs(x)>0.75 || Math.abs(y)>0.75 ||
                touch.active() || SharingWindow.front()!=null) {
            notice(PopupMotion.UNAVAILABLE);return;
        }
        var display=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if(display==null){notice(PopupMotion.UNAVAILABLE);return;}
        Point screen=new Point();
        display.getRealSize(screen);
        if(width==0 && height==0){width=screen.x;height=screen.y;}
        int dp=Math.max(1,Math.round(getResources().getDisplayMetrics().density));
        long client=ShareEngine.standbyViewer();
        var plan=PopupPlan.create(start,screen.x,screen.y,dp,(int)Math.round(x*screen.x),
            (int)Math.round(y*screen.y),resize,systemEdges(display,dp));
        popup.start(plan,()->{
            if(!controlEnabled() || !ShareEngine.viewerActive() || client!=ShareEngine.standbyViewer())return null;
            Point now=new Point();
            display.getRealSize(now);
            if(!screen.equals(now))return null;
            return StandbyService.popup(target,dp);
        });
    }
    @SuppressWarnings("deprecation")
    private void input(JSONObject event) {
        if (!controlEnabled()) {
            cancelPress();
            return;
        }
        String kind=event.optString("kind");
        String key=event.optString("key");
        if (kind.equals("cancel")) {cancelPress();return;}
        if (kind.equals("key") && key.equals("Home")) {
            cancelPress();
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        if (kind.equals("window-begin")){pinPopup();return;}
        if(kind.equals("window-move") || kind.equals("window-resize")){
            positionPopup(event.optDouble("x",Double.NaN),event.optDouble("y",Double.NaN),kind.equals("window-resize"));
            return;
        }
        if(popup.active())return;
        if(kind.equals("down") || kind.equals("key"))pinned=null;
        var front=SharingWindow.front();
        boolean canDispatch=target.canTouch(front!=null);
        if (front!=null) {
            touch.cancel();
            if (windowTap.input(kind,event.optDouble("x",Double.NaN),event.optDouble("y",Double.NaN),
                    SystemClock.uptimeMillis(),SharingWindow.frame(front)) && front==SharingWindow.front()) {
                if (!front.moveTaskToBack(true)) notice(2);
            } else if (kind.equals("up")) notice(2);
            return;
        }
        windowTap.reset();
        if (!canDispatch && (kind.equals("key") || target.lastApp()<0)) {
            if (kind.equals("up") || kind.equals("key")) notice(1);
            return;
        }
        if (kind.equals("key")) {
            cancelPress();
            if (key.equals("Escape")) performGlobalAction(GLOBAL_ACTION_BACK);
            else if (key.equals("AppSwitch")) performGlobalAction(GLOBAL_ACTION_RECENTS);
            return;
        }
        Point size=new Point();
        Display display=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display==null) {cancelPress();return;}
        display.getRealSize(size);
        if (size.x!=width || size.y!=height) {
            cancelPress();
            width=size.x;height=size.y;
        }
        double nx=event.optDouble("x",Double.NaN),ny=event.optDouble("y",Double.NaN);
        if (!(nx>=0 && nx<=1 && ny>=0 && ny<=1) || width<2 || height<2) {cancelPress();return;}
        float x=(float)nx*(width-1);
        float y=(float)ny*(height-1);
        if(!canDispatch && !safePopup(Math.round(x),Math.round(y),touch.tracking())) {
            cancelPress();
            if(kind.equals("up"))notice(1);
            return;
        }
        long now=SystemClock.uptimeMillis();
        switch(kind) {
            case "down" -> touch.down(x,y,now);
            case "move" -> touch.move(x,y,now);
            case "up" -> touch.up(x,y,now);
            case "wheel" -> {
                double dy=event.optDouble("dy",0);
                if(!Double.isFinite(dy) || Math.abs(dy)<1 || touch.active())return;
                Path path=new Path();path.moveTo(x,y);
                path.lineTo(x,Math.max(2,Math.min(height-2,y-(float)Math.copySign(Math.min(height*0.45,Math.abs(dy)*4),dy))));
                dispatchGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path,0,180)).build(),null,main);
            }
            default -> { /* No hover or keyboard text injection. */ }
        }
    }
    static GestureDescription.StrokeDescription stroke(DragStream.Step step,
            GestureDescription.StrokeDescription predecessor) {
        Path path=new Path();
        path.moveTo(step.x0(),step.y0());
        if (step.x0()!=step.x1() || step.y0()!=step.y1()) path.lineTo(step.x1(),step.y1());
        return step.first()
            ? new GestureDescription.StrokeDescription(path,0,step.duration(),!step.last())
            : predecessor.continueStroke(path,0,step.duration(),!step.last());
    }
    private boolean submit(DragStream.Step step,Consumer<Boolean> done) {
        // An ending continuation releases a contact, never starts a new touch.
        boolean release=!step.first() && step.last() && step.x0()==step.x1() && step.y0()==step.y1();
        if (!release && (!controlEnabled() || SharingWindow.front()!=null ||
                (!target.canTouch(false) && !safePopup(Math.round(step.x0()),Math.round(step.y0()),!step.first())) ||
                getSystemService(KeyguardManager.class).isDeviceLocked())) return false;
        if (!step.first() && previous==null) return false;
        try {
            var stroke=stroke(step,previous);
            var gesture=new GestureDescription.Builder().addStroke(stroke).build();
            var callback=new GestureResultCallback(){
                boolean finished;
                final Runnable timeout=()->finish(false);
                void finish(boolean ok) {
                    if (finished) return;
                    finished=true;
                    main.removeCallbacks(timeout);
                    previous=ok && !step.last()?stroke:null;
                    if (!ok) notice(3);
                    else if (step.first() && !step.last() && step.x0()==step.x1() &&
                            step.y0()==step.y1() && touch.tracking()) notice(4);
                    done.accept(ok);
                }
                @Override public void onCompleted(GestureDescription g){finish(true);}
                @Override public void onCancelled(GestureDescription g){finish(false);}
            };
            if (dispatchGesture(gesture,callback,main)) {
                main.postDelayed(callback.timeout,step.duration()+1000);
                return true;
            }
        } catch (IllegalArgumentException|IllegalStateException ignored) { /* stale display */ }
        previous=null;
        notice(3);
        return false;
    }
}
