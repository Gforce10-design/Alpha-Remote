package kr.local.alpharemote;

/**
 * Only foreground events choose an input target. The activity still showing
 * during a window animation may suppress one event, never overwrite a newer
 * decision. No view tree or text is read. Main thread only.
 */
final class TouchTarget {
    private int windowId = -1;
    private String allowedApp;

    void block() {
        windowId = -1;
        allowedApp = null;
    }

    /** Return true only if an in-flight press should be cancelled. */
    boolean window(String app,int id,String self) {
        if (app == null || !app.contains(".") || app.equals(self) ||
                app.contains("settings") || app.contains("systemui") ||
                app.contains("permissioncontroller") || app.contains("packageinstaller") ||
                app.contains("credential") || app.contains("keyguard") || app.contains("droidpod")) {
            block();
            return true;
        }
        boolean changed = id < 0 || windowId != id || !app.equals(allowedApp);
        windowId = id;
        allowedApp = app;
        return changed;
    }

    boolean canTouch(boolean sharingWindowFocused) {
        return !sharingWindowFocused && allowedApp != null;
    }
}
