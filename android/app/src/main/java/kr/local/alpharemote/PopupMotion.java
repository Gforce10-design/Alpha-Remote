package kr.local.alpharemote;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** One user request at a time. All callbacks are serialized on the main thread. */
final class PopupMotion {
    private static final int MAX_READBACKS=8;
    static final int UNAVAILABLE=5, FINISHED=6, UNCHANGED=7, INTERRUPTED=8;
    interface Driver {
        boolean swipe(PopupPlan.Swipe path,Consumer<Boolean> complete);
        void after(long millis,Runnable action);
        void result(int message);
        default boolean settling(int windowId){return false;}
    }
    private final Driver driver;
    private PopupPlan plan;
    private Supplier<PopupPlan.Box> current;
    private long ticket;
    PopupMotion(Driver driver){this.driver=driver;}
    boolean active(){return plan!=null;}
    void cancel(){ticket++;plan=null;current=null;}
    void focus(int id){
        if(active() && plan.start().id()!=id)end(INTERRUPTED);
    }
    void focus(TouchTarget target){
        if(active() && plan.start().id()!=target.previousWindow())focus(target.eligibleWindow());
    }
    void start(PopupPlan value,Supplier<PopupPlan.Box> fresh) {
        if(active())return;
        if(value==null || !value.start().equals(fresh.get())){
            driver.result(UNAVAILABLE);return;
        }
        plan=value;current=fresh;
        send(value.first(),false);
    }
    private void end(int message){
        cancel();driver.result(message);
    }
    private void send(PopupPlan.Swipe path,boolean second) {
        long part=++ticket;
        if(!driver.swipe(path,ok->{
            if(part!=ticket || !active())return;
            if(!ok){end(INTERRUPTED);return;}
            // The resize animation can outlive the gesture callback. Wait
            // for the first geometry commit before comparing stable samples.
            driver.after(540,()->verify(part,second,0,null));
        })){
            end(UNCHANGED);return;
        }
        driver.after(2200,()->{if(active() && part==ticket)end(INTERRUPTED);});
    }
    private void verify(long part,boolean second,int attempt,PopupPlan.Box previous){
        if(!active() || part!=ticket)return;
        var now=current.get();
        if(now==null && attempt<MAX_READBACKS && driver.settling(plan.start().id())){
            driver.after(120,()->verify(part,second,attempt+1,null));
            return;
        }
        if(now==null || now.id()!=plan.start().id()){end(INTERRUPTED);return;}
        // The caption and body can settle on different display frames.
        // Two reads in the same event-loop iteration can both be stale.
        if(!now.equals(previous)){
            if(attempt<MAX_READBACKS)driver.after(100,()->verify(part,second,attempt+1,now));
            else end(INTERRUPTED);
            return;
        }
        if(plan.finished(now)){end(FINISHED);return;}
        if(!second){
            var path=plan.second(now);
            if(path!=null){
                // Never reuse the original dimensions or follow a focus change.
                if(!now.equals(current.get())){end(INTERRUPTED);return;}
                send(path,true);return;
            }
        }
        // Window managers publish final bounds asynchronously. Read again,
        // without repeating input or touching an unexpected window.
        if(attempt<MAX_READBACKS)driver.after(105,()->verify(part,second,attempt+1,now));
        else end(now.equals(plan.start())?UNCHANGED:INTERRUPTED);
    }
}
