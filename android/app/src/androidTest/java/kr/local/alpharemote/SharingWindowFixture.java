package kr.local.alpharemote;

import android.app.ActivityOptions;
import android.accessibilityservice.GestureDescription;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import java.lang.reflect.Method;
import org.json.JSONObject;

/** On a disposable tablet emulator only, with Clock behind a freeform ShareActivity.
 * No projection, accessibility grant, account, real gesture, or remote connection. */
final class SharingWindowFixture {
    private SharingWindowFixture() {}
    private static void checkContinuations() {
        GestureDescription.StrokeDescription previous=null;
        for (var step:new DragStream.Step[]{
                new DragStream.Step(120,205,140,230,18,true,false),
                new DragStream.Step(140,230,300,420,18,false,false),
                new DragStream.Step(300,420,300,420,12,false,true),
                new DragStream.Step(80,150,80,150,55,true,true)}) {
            previous=RemoteTouch.stroke(step,previous);
            var gesture=new GestureDescription.Builder().addStroke(previous).build();
            if (gesture.getStrokeCount()!=1 || previous.willContinue()==step.last() ||
                    previous.getDuration()!=step.duration()) throw new AssertionError("invalid drag segment");
        }
    }
    private static void tap(Instrumentation test,RemoteTouch receiver,Method method,Point screen,
                            int x,int y,boolean touch) throws Exception {
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        test.runOnMainSync(()->{
            try {
                ScreenShareService.running=true;
                ScreenShareService.controlling=touch;
                for (String kind:new String[]{"down","up"}) {
                    var event=new JSONObject().put("kind",kind).put("x",x/(double)(screen.x-1))
                        .put("y",y/(double)(screen.y-1));
                    method.invoke(receiver,event);
                }
            } catch(Throwable e) {failure.set(e);}
            finally {ScreenShareService.controlling=false;ScreenShareService.running=false;}
        });
        if (failure.get()!=null) throw new AssertionError("input failed: "+failure.get().getCause());
        SystemClock.sleep(500);
    }
    @SuppressWarnings("deprecation")
    static void run(Instrumentation test) throws Exception {
        if (!"ranchu".equals(Build.HARDWARE) || ScreenShareService.running ||
                ScreenShareService.controlling || !"off".equals(ShareEngine.phase()))
            throw new AssertionError("use a fresh emulator without sharing");
        checkContinuations();
        var context=test.getTargetContext();
        var options=ActivityOptions.makeBasic().setLaunchBounds(new Rect(1010,140,2280,1400));
        var launch=new Intent(context,ShareActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        var front=(ShareActivity)test.startActivitySync(launch,options.toBundle());
        try {
            test.waitForIdleSync();
            SystemClock.sleep(700);
            var display=context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            Point screen=new Point();
            display.getRealSize(screen);
            int[] xy=new int[2];
            View root=front.getWindow().getDecorView();
            test.runOnMainSync(()->root.getLocationOnScreen(xy));
            Rect bounds=new Rect(xy[0],xy[1],xy[0]+root.getWidth(),xy[1]+root.getHeight());
            if (!front.hasWindowFocus() || !front.isInMultiWindowMode() || bounds.left<500)
                throw new AssertionError("freeform precondition failed "+bounds+" focus="+front.hasWindowFocus());
            Bundle note=new Bundle();
            note.putString("fixture","overlap "+bounds+" "+screen);
            test.sendStatus(7,note);
            SystemClock.sleep(1800);
            // These are the same normalized actions the phone's direct viewer sends.
            // The service starts denied, just as when the share window owns focus.
            var receiver=new RemoteTouch();
            Method method=RemoteTouch.class.getDeclaredMethod("input",JSONObject.class);
            method.setAccessible(true);
            tap(test,receiver,method,screen,300,620,false);
            if (!front.hasWindowFocus()) throw new AssertionError("view-only input lowered the share window");
            tap(test,receiver,method,screen,bounds.centerX(),bounds.centerY(),true);
            if (!front.hasWindowFocus()) throw new AssertionError("tap inside the protected window leaked out");
            tap(test,receiver,method,screen,bounds.left-1,bounds.centerY(),true);
            if (!front.hasWindowFocus()) throw new AssertionError("border tap lowered the share window");
            tap(test,receiver,method,screen,300,620,true);
            SystemClock.sleep(220);
            if (front.hasWindowFocus()) throw new AssertionError("tap on visible Clock left Alpha Remote in front");
            if (front.isFinishing() || front.isDestroyed()) throw new AssertionError("share task closed instead of minimized");
            note.putString("fixture","lowered");
            test.sendStatus(7,note);
            SystemClock.sleep(1200);
        } finally {test.runOnMainSync(front::finish);}
    }
}
