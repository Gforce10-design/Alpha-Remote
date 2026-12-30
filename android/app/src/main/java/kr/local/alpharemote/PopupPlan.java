package kr.local.alpharemote;

/**
 * Remote-controlled popup positioning on devices that expose a separate
 * caption but do not accept continuous accessibility strokes on that caption.
 * A move expands one corner, then moves the opposite corner by the measured
 * displacement. Only a verified, still-focused popup may receive a follow-up.
 */
record PopupPlan(Box start,boolean resize,boolean firstTop,int dx,int dy,int slop) {
    record Box(int id,int left,int top,int right,int bottom) {
        int width(){return right-left;}
        int height(){return bottom-top;}
        Swipe corner(boolean topLeft,int dx,int dy) {
            int x=topLeft?left+2:right-2;
            int y=topLeft?top+2:bottom-2;
            return new Swipe(x,y,x+dx,y+dy);
        }
    }
    record Swipe(int x,int y,int endX,int endY) {}
    record Edges(int left,int top,int right,int bottom) {}
    private static int clip(int v,int low,int high){return Math.max(low,Math.min(high,v));}

    static PopupPlan create(Box b,int width,int height,int dp,int dx,int dy,boolean resize) {
        return create(b,width,height,dp,dx,dy,resize,new Edges(0,0,0,0));
    }
    static PopupPlan create(Box b,int width,int height,int dp,int dx,int dy,boolean resize,Edges system) {
        if (b==null || b.id<0 || dp<1 || width<1 || height<1 || b.left<2*dp || b.top<2*dp ||
                b.right>width-2*dp || b.bottom>height-2*dp || b.width()<120*dp || b.height()<120*dp)
            return null;
        // A two-part move must never start unless both of its grips are
        // reachable. Starting at an OS back edge can send the app Home.
        if ((!resize && (b.left+2<=system.left || b.top+2<=system.top)) ||
                width-b.right+2<=system.right || height-b.bottom+2<=system.bottom)return null;
        // Keep the gesture out of the notification area and taskbar. If a
        // popup already touches those insets, only allow motion away.
        int left=Math.min(b.left,Math.max(36*dp,system.left+6*dp));
        int top=Math.min(b.top,Math.max(36*dp,system.top+6*dp));
        int right=Math.max(b.right,width-Math.max(36*dp,system.right+6*dp));
        int bottom=Math.max(b.bottom,height-Math.max(68*dp,system.bottom+6*dp));
        dx=clip(dx,resize?Math.min(0,160*dp-b.width()):left-b.left,right-b.right);
        dy=clip(dy,resize?Math.min(0,160*dp-b.height()):top-b.top,bottom-b.bottom);
        if(Math.hypot(dx,dy)<8*dp)return null;
        boolean firstTop=!resize && (Math.abs(dx)>=Math.abs(dy)?dx<0:dy<0);
        if(!resize){
            int w=b.width()+(firstTop?-dx:dx),h=b.height()+(firstTop?-dy:dy);
            if(w<120*dp || h<120*dp)return null;
        }
        return new PopupPlan(b,resize,firstTop,dx,dy,3*dp);
    }
    Swipe first(){return start.corner(firstTop,dx,dy);}
    private boolean close(int a,int b){return Math.abs(a-b)<=slop;}
    boolean finished(Box after) {
        return after!=null && after.id==start.id &&
            close(after.left,start.left+(resize?0:dx)) && close(after.top,start.top+(resize?0:dy)) &&
            close(after.right,start.right+dx) && close(after.bottom,start.bottom+dy);
    }
    Swipe second(Box now) {
        if(resize || now==null || now.id!=start.id || finished(now))return null;
        int ax=now.left-start.left,ay=now.top-start.top;
        int bx=now.right-start.right,by=now.bottom-start.bottom;
        int mx=firstTop?ax:bx,my=firstTop?ay:by;
        if(!close(firstTop?bx:ax,0) || !close(firstTop?by:ay,0) ||
           !close(mx,dx) || !close(my,dy) || Math.hypot(mx,my)<=slop)return null;
        return now.corner(!firstTop,mx,my);
    }
}
