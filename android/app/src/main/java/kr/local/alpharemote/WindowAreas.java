package kr.local.alpharemote;

import java.util.List;

/** All geometry is ephemeral. No titles, text, node trees, screenshots or content descriptions. */
final class WindowAreas {
    record Area(int id,boolean app,boolean active,boolean focused,int layer,int l,int t,int r,int b) {
        boolean inside(int x,int y){return x>=l && x<r && y>=t && y<b;}
        boolean overlaps(Area a){return l<a.r && r>a.l && t<a.b && b>a.t;}
    }
    private WindowAreas(){}
    // A nonfocused desktop title strip can generate a system window event
    // even when the same regular application still owns the active window.
    static boolean samePopup(List<Area> windows,int previous,int eventId,int dp,int x,int y,boolean ongoing){
        if(previous<0 || dp<1 || windows.isEmpty())return false;
        Area app=null;
        for(Area a:windows) {
            if(a.active || a.focused) {
                if(a.id!=previous || !a.app || !a.active || !a.focused || app!=null)return false;
                app=a;
            }
        }
        if(app==null || app.r-app.l<100*dp || app.b-app.t<110*dp)return false;
        if(!ongoing && !app.inside(x,y))return false;
        boolean hasCaption=false;
        for(Area a:windows){
            if(a.id==previous || a.layer<=app.layer || !app.overlaps(a))continue;
            int h=a.b-a.t;
            boolean title=a.app && !a.active && !a.focused &&
                Math.abs(a.l-app.l)<=dp && Math.abs(a.r-app.r)<=dp && Math.abs(a.t-app.t)<=dp &&
                h>=12*dp && h<=64*dp && h*4<app.b-app.t;
            if(!title || hasCaption || (eventId>=0 && eventId!=a.id))return false;
            // Reject notification shade, IME and system overlays. Only the
            // center grip and the very edge can be used on a title strip.
            if(!ongoing && a.inside(x,y)){
                int edge=5*dp;
                boolean corner=(x-app.l<edge || app.r-x<=edge) && y-app.t<edge;
                if(!corner && Math.abs(x-(app.l+app.r)/2)>(app.r-app.l)/4)return false;
            }
            hasCaption=true;
        }
        return hasCaption;
    }
    static PopupPlan.Box popup(List<Area> windows,int expectedId,int eventId,int dp) {
        if(!samePopup(windows,expectedId,eventId,dp,0,0,true))return null;
        for (Area w:windows) if(w.id==expectedId)
            return new PopupPlan.Box(w.id,w.l,w.t,w.r,w.b);
        return null;
    }
    static PopupPlan.Box popup(List<Area> windows,TouchTarget target,int dp) {
        if(confirmed(windows,target,dp,0,0,true))return popup(windows,target.body(),target.strip(),dp);
        var box=popup(windows,target.eligibleWindow(),target.systemEvent(),dp);
        if(box!=null){
            for(Area a:windows)if(a.id!=box.id() && a.app && !a.active && !a.focused &&
                    Math.abs(a.l-box.left())<=dp && Math.abs(a.t-box.top())<=dp &&
                    Math.abs(a.r-box.right())<=dp && a.b-a.t>=12*dp && a.b-a.t<=64*dp &&
                    samePopup(windows,box.id(),a.id,dp,0,0,true)){
                target.remember(box.id(),a.id);break;
            }
            return box;
        }
        // Some apps publish the title bar as their final state event. Use
        // the previous ID only when both events were from the same regular
        // app AND the newer ID is exactly its non-focused title strip.
        if(target.previousWindow()<0 || target.eligibleWindow()<0 || target.systemEvent()>=0)return null;
        box=popup(windows,target.previousWindow(),target.eligibleWindow(),dp);
        if(box!=null)target.remember(box.id(),target.eligibleWindow());
        return box;
    }
    static boolean confirmed(List<Area> windows,TouchTarget target,int dp,int x,int y,boolean ongoing) {
        // A window-state event can reference the OS's temporary resize
        // surface after it has disappeared. Require the exact prior pair,
        // current focus, geometry, hit region and no intervening overlay.
        return target.body()>=0 && target.strip()>=0 &&
            samePopup(windows,target.body(),target.strip(),dp,x,y,ongoing);
    }
    // For deciding whether to read the bounds again ONLY. A moving label
    // can lag the application by a display frame. Never dispatch from here.
    static boolean settling(List<Area> windows,TouchTarget target,int id,int dp) {
        if(id<0 || (id!=target.eligibleWindow() && id!=target.previousWindow()))return false;
        Area app=null;
        for(Area a:windows)if(a.active || a.focused){
            if(a.id!=id || !a.active || !a.focused || !a.app || app!=null)return false;
            app=a;
        }
        if(app==null)return false;
        boolean strip=false;
        for(Area a:windows) {
            if(a.id==id || a.layer<=app.layer || !a.overlaps(app))continue;
            boolean known=id==target.body() && a.id==target.strip();
            if(strip || !a.app || a.b-a.t<12*dp || a.b-a.t>64*dp ||
                    (!known && (Math.abs(a.l-app.l)>32*dp || Math.abs(a.t-app.t)>32*dp || Math.abs(a.r-app.r)>32*dp)))
                return false;
            strip=true;
        }
        return strip;
    }
}
