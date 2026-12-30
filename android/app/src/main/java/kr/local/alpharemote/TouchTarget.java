package kr.local.alpharemote;

/**
 * Only foreground events choose an input target. The activity still showing
 * during a window animation may suppress one event, never overwrite a newer
 * decision. No view tree or text is read. Main thread only.
 */
final class TouchTarget {
    private int windowId = -1;
    private String allowedApp;
    private int lastApp=-1, systemEvent=-1, previousSameApp=-1;
    // Hints for rechecking a popup after a transient resize overlay. They
    // never authorize touch by themselves and are discarded on a real switch.
    private int knownBody=-1,knownStrip=-1;
    int body(){return knownBody;}
    int strip(){return knownStrip;}
    void remember(int app,int caption){
        if(app<0 || caption<0 || app==caption || (app!=eligibleWindow() && app!=previousSameApp))return;
        knownBody=app;knownStrip=caption;
    }
    void forget(){knownBody=knownStrip=-1;}
    int lastApp(){return lastApp;}
    int eligibleWindow(){return allowedApp!=null?windowId:lastApp;}
    int previousWindow(){return previousSameApp;}
    int systemEvent(){return systemEvent;}
    void removed(int id) {
        if(id<0)return;
        if(id==knownBody){block();return;}
        if(id==knownStrip)forget();
        if(id==lastApp || id==windowId)block();
        else if(id>=0 && systemEvent==id)systemEvent=-1;
        if(id>=0 && id==previousSameApp)previousSameApp=-1;
    }

    void block() {
        forget();
        windowId = -1;
        allowedApp = null;
        lastApp=systemEvent=previousSameApp=-1;
    }

    /** Return true only if an in-flight press should be cancelled. */
    boolean window(String app,int id,String self) {
        if ("com.android.systemui".equals(app) || ("android".equals(app) && knownBody>=0)) {
            if(knownBody>=0)lastApp=knownBody;
            else if(allowedApp!=null)lastApp=windowId;
            systemEvent=id;
            allowedApp=null;
            windowId=-1;
            return true;
        }
        if (app == null || !app.contains(".") || app.equals(self) ||
                app.contains("settings") || app.contains("systemui") ||
                app.contains("permissioncontroller") || app.contains("packageinstaller") ||
                app.contains("credential") || app.contains("keyguard") || app.contains("droidpod")) {
            block();
            return true;
        }
        boolean changed = id < 0 || windowId != id || !app.equals(allowedApp);
        if(id!=knownBody && id!=knownStrip)forget();
        if(changed)previousSameApp=id>=0 && app.equals(allowedApp)?windowId:-1;
        windowId = id;
        allowedApp = app;
        lastApp=systemEvent=-1;
        return changed;
    }

    boolean canTouch(boolean sharingWindowFocused) {
        return !sharingWindowFocused && allowedApp != null;
    }
}
