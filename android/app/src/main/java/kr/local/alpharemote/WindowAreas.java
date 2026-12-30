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
            if(!title || hasCaption)return false;
            // Reject notification shade, IME and system overlays. Only the
            // center grip and the very edge can be used on a title strip.
            if(!ongoing && a.inside(x,y)){
                int edge=5*dp;
                boolean corner=(x-app.l<edge || app.r-x<=edge) && y-app.t<edge;
                if(!corner && Math.abs(x-(app.l+app.r)/2)>(app.r-app.l)/4)return false;
            }
            hasCaption=eventId==a.id || eventId<0;
        }
        return hasCaption;
    }
}
