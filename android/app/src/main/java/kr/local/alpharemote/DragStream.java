package kr.local.alpharemote;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * Serialize Android gesture continuations. Each press owns just its most
 * recent destination, so a slow device never has to play through old moves.
 * Driver callbacks and the input reader both run on the main thread.
 */
final class DragStream {
    record Step(float x0,float y0,float x1,float y1,long duration,boolean first,boolean last) {}
    interface Driver { boolean dispatch(Step step,Consumer<Boolean> result); }
    private static final class Press {
        float sentX,sentY,x,y;
        long began,updated;
        boolean started,ended;
        Press(float x,float y,long now) {
            sentX=this.x=x; sentY=this.y=y; began=updated=now;
        }
    }
    private final Driver driver;
    private final ArrayDeque<Press> pending=new ArrayDeque<>();
    private Press finger;
    private boolean busy;
    private long generation;

    DragStream(Driver driver) {this.driver=driver;}
    boolean active(){return !pending.isEmpty();}
    boolean tracking(){return finger!=null && finger.started;}

    void down(float x,float y,long now) {
        if (finger!=null) cancel();
        if (pending.size()>=3) return;
        finger=new Press(Math.round(x),Math.round(y),now);
        pending.addLast(finger);
    }
    void move(float x,float y,long now) { point(x,y,now,false); }
    void up(float x,float y,long now) { point(x,y,now,true); }

    private void point(float x,float y,long now,boolean finishing) {
        Press p=finger;
        if (p==null) return;
        if (now<p.began || now-p.began>10000) {cancel();return;}
        p.updated=now;
        // GestureDescription samples whole screen pixels. Supplying a
        // continuation entirely inside one pixel creates no MotionEvent,
        // so Android reports the whole gesture as cancelled. Quantize
        // before coalescing, and always allow the final UP at rest.
        p.x=Math.round(x);p.y=Math.round(y);
        if (finishing) {finger=null;p.ended=true;}
        pump();
    }
    void tick(long now,boolean connected) {
        if (!connected || (finger!=null && (now-finger.updated>2500 || now-finger.began>10000))) {
            cancel();
            return;
        }
        // Start the Android long-press clock while the finger is still.
        // A down/up already waiting in the same batch stays a single tap.
        if (finger!=null && !finger.started && pending.peek()==finger && now-finger.began>=48)
            pump(true);
    }
    void cancel() {
        finger=null;
        Press p=pending.peek();
        pending.clear();
        if (p==null || !p.started) return;
        // Do not synthesize a click or let the next window receive a queued
        // move. Only release a pointer that Android already accepted.
        p.x=p.sentX;p.y=p.sentY;p.ended=true;
        pending.addLast(p);
        pump();
    }
    private void pump() { pump(false); }
    private void pump(boolean startHold) {
        Press p=pending.peek();
        if (p==null || busy) return;
        double distance=Math.hypot(p.x-p.sentX,p.y-p.sentY);
        if (!p.ended && (p.started ? distance==0 : distance<=5 && !startHold)) return;
        boolean first=!p.started, last=p.ended;
        if (first && distance<=5) {p.x=p.sentX;p.y=p.sentY;}
        long duration=first && last ? Math.max(55,Math.min(1600,p.updated-p.began)) : last ? 12 : 18;
        Step step=new Step(p.sentX,p.sentY,p.x,p.y,duration,first,last);
        p.started=true;p.sentX=p.x;p.sentY=p.y;
        busy=true;
        long ticket=++generation;
        boolean accepted=driver.dispatch(step,ok->complete(ticket,last,ok));
        if (!accepted) complete(ticket,last,false);
    }
    private void complete(long ticket,boolean last,boolean ok) {
        if (!busy || ticket!=generation) return;
        busy=false;
        if (!ok) {finger=null;pending.clear();return;}
        if (last) pending.pollFirst();
        pump();
    }
}
