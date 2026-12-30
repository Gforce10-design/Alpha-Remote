package kr.local.alpharemote;
import java.util.ArrayList;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;
public class PopupMotionTest {
    static final class Lab implements PopupMotion.Driver{
        final PopupPlan.Box start=new PopupPlan.Box(11,809,130,2161,1132);
        final PopupPlan.Box halfway=new PopupPlan.Box(11,649,130,2161,1132);
        PopupPlan.Box now=start;
        int response;
        Consumer<Boolean> pending;
        ArrayList<PopupPlan.Swipe> actions=new ArrayList<>();
        ArrayList<Runnable> checks=new ArrayList<>();
        ArrayList<Runnable> timeouts=new ArrayList<>();
        PopupMotion move=new PopupMotion(this);
        void begin(){move.start(PopupPlan.create(start,2800,1752,2,-160,0,false),()->now);}
        public boolean swipe(PopupPlan.Swipe path,Consumer<Boolean> end){actions.add(path);pending=end;return true;}
        public void after(long ms,Runnable r){(ms>1500?timeouts:checks).add(r);}
        public void result(int id){response=id;}
        void finish(){pending.accept(true);while(!checks.isEmpty())checks.remove(0).run();}
    }
    @Test public void checksActualDimensionsAndSendsOnlyOneFollowup(){
        var l=new Lab();l.begin();l.begin();l.now=l.halfway;l.finish();
        assertEquals(2,l.actions.size());
        l.now=new PopupPlan.Box(11,649,130,2001,1132);l.finish();
        l.timeouts.forEach(Runnable::run);
        assertFalse(l.move.active());assertEquals(PopupMotion.FINISHED,l.response);
    }
    @Test public void lostFocusDisconnectOrTimeoutNeverDispatchesTheSecondCorner(){
        for(int i=0;i<5;i++) {
            var l=new Lab();l.begin();l.now=l.halfway;
            switch(i){
                case 0->l.move.focus(12);
                case 1->l.move.cancel();
                case 2->l.timeouts.get(0).run();
                case 3->l.now=null;
                default->l.pending.accept(false);
            }
            l.finish();
            assertEquals(1,l.actions.size());assertFalse(l.move.active());
            assertNotEquals(PopupMotion.FINISHED,l.response);
        }
    }
    @Test public void noMovementIsNotReportedAsSuccessOrRetried(){
        var l=new Lab();l.begin();l.finish();
        assertEquals(1,l.actions.size());assertEquals(PopupMotion.UNCHANGED,l.response);
    }
}
