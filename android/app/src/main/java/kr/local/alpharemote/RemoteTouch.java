package kr.local.alpharemote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.graphics.Path;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Explicit, attended remote assistance. No window-content or notification access. */
public final class RemoteTouch extends AccessibilityService {
    private static RemoteTouch instance;
    private boolean permitted;
    private final ShareWindowTap windowTap=new ShareWindowTap();
    static void clearPress() {
        if (instance!=null) {instance.pressed=0;instance.windowTap.reset();}
    }
    private float downX,downY;
    private long pressed;
    @Override protected void onServiceConnected(){instance=this;}
    @Override public void onDestroy(){if(instance==this)instance=null;super.onDestroy();}
    @Override public void onInterrupt(){permitted=false;pressed=0;windowTap.reset();}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if (event.getEventType()!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        String app=String.valueOf(event.getPackageName());
        permitted = app.contains(".") && !app.equals(getPackageName()) &&
            !app.contains("settings") && !app.contains("systemui") &&
            !app.contains("permissioncontroller") && !app.contains("packageinstaller") &&
            !app.contains("credential") && !app.contains("keyguard") && !app.contains("droidpod");
        pressed=0;
        windowTap.reset();
    }
    static boolean available(){return instance!=null;}
    static void deliver(byte[] data) {
        RemoteTouch receiver=instance;
        if (receiver==null || !ScreenShareService.controlling ||
                receiver.getSystemService(KeyguardManager.class).isDeviceLocked()) {clearPress(); return;}
        try{
            JSONArray list=new JSONArray(new String(data, StandardCharsets.UTF_8));
            for(int i=0;i<list.length();i++)receiver.input(list.getJSONObject(i));
        } catch (Exception ignored) {clearPress();}
    }
    @SuppressWarnings("deprecation")
    private void input(JSONObject event) {
        if (!ScreenShareService.running || !ScreenShareService.controlling) {
            windowTap.reset(); pressed=0; return;
        }
        String kind=event.optString("kind");
        String key=event.optString("key");
        if (kind.equals("key") && key.equals("Home")) {
            windowTap.reset(); pressed=0;
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        var front=SharingWindow.front();
        if (front!=null) {
            // The settings UI stays protected. Only lower this app's task.
            // Wait for a new eligible focus event before accepting gestures.
            permitted=false;
            pressed=0;
            if (windowTap.input(kind,event.optDouble("x",Double.NaN),event.optDouble("y",Double.NaN),
                    SystemClock.uptimeMillis(),SharingWindow.frame(front)) &&
                    front==SharingWindow.front()) {
                front.moveTaskToBack(true);
            }
            return;
        }
        windowTap.reset();
        if (!permitted) return;
        Point size=new Point();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        float x=(float)event.optDouble("x",0)*(size.x-1);
        float y=(float)event.optDouble("y",0)*(size.y-1);
        switch(kind) {
        case "down" -> { downX=x;downY=y;pressed=SystemClock.uptimeMillis(); }
        case "up" -> {
            if(pressed==0)return;
            long elapsed=SystemClock.uptimeMillis()-pressed;
            pressed=0;
            if(elapsed>10000)return;
            Path path=new Path();path.moveTo(downX,downY);
            if(Math.hypot(downX-x,downY-y)>5)path.lineTo(x,y);
            gesture(path, Math.max(55,Math.min(1600,elapsed)));
        }
        case "wheel" -> {
            double dy=event.optDouble("dy",0);
            if(Math.abs(dy)<1)return;
            Path path=new Path();path.moveTo(x,y);
            path.lineTo(x,Math.max(2,Math.min(size.y-2,y-(float)Math.copySign(Math.min(size.y*0.45,Math.abs(dy)*4),dy))));
            gesture(path,180);
        }
        case "key" -> {
            if (key.equals("Escape")) performGlobalAction(GLOBAL_ACTION_BACK);
            else if (key.equals("AppSwitch")) performGlobalAction(GLOBAL_ACTION_RECENTS);
        }
        default -> { /* Pointer hover and typing are handled by the on-screen keyboard. */ }
        }
    }
    private void gesture(Path p,long ms){
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p,0,ms)).build();
        dispatchGesture(gesture,null,null);
    }
}
