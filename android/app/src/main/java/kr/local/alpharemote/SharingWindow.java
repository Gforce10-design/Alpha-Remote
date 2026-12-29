package kr.local.alpharemote;

import android.app.Activity;
import android.graphics.Point;
import android.view.Display;
import android.view.View;
import android.view.ViewConfiguration;
import java.lang.ref.WeakReference;

/** Main-thread only. Knows our Activity bounds, never queries other windows. */
final class SharingWindow {
    private static WeakReference<Activity> current=new WeakReference<>(null);
    private static long focus;
    private SharingWindow() {}

    static void focusChanged(Activity activity,boolean focused) {
        if (focused) {
            current=new WeakReference<>(activity);
            RemoteTouch.protectSharingWindow();
        }
        else if (current.get()==activity) current.clear();
        else return;
        ++focus;
    }

    static Activity front() {
        Activity a=current.get();
        if (a==null || a.isDestroyed() || a.isFinishing() || !a.hasWindowFocus()) return null;
        if (a instanceof MainActivity main && !main.sharingHome()) return null;
        return a;
    }

    @SuppressWarnings("deprecation")
    static ShareWindowTap.Bounds frame(Activity a) {
        if (!a.isInMultiWindowMode() || a.isInPictureInPictureMode()) return null;
        View decor=a.getWindow().getDecorView();
        Display display=decor.getDisplay();
        if (display==null || display.getDisplayId()!=Display.DEFAULT_DISPLAY ||
                !decor.isShown() || !decor.isLaidOut()) return null;
        int[] xy=new int[2];
        decor.getLocationOnScreen(xy);
        Point screen=new Point();
        display.getRealSize(screen);
        return new ShareWindowTap.Bounds(focus,screen.x,screen.y,xy[0],xy[1],
            xy[0]+decor.getWidth(),xy[1]+decor.getHeight(),ViewConfiguration.get(a).getScaledTouchSlop());
    }
}
