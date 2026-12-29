package kr.local.alpharemote;

import java.util.ArrayList;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class DragStreamTest {
    static class Device implements DragStream.Driver {
        final ArrayList<DragStream.Step> steps=new ArrayList<>();
        Consumer<Boolean> pending;
        boolean accepts=true;
        @Override public boolean dispatch(DragStream.Step step,Consumer<Boolean> result) {
            assertNull("previous segment still running",pending);
            steps.add(step);
            if(accepts)pending=result;
            return accepts;
        }
        void complete(boolean ok) {
            var done=pending;
            pending=null;
            done.accept(ok);
        }
    }
    @Test public void movementIsVisibleBeforeReleaseAndKeepsOnlyLatestPoint() {
        var d=new Device();var stream=new DragStream(d);
        stream.down(30,20,20);stream.move(45,40,39);
        assertEquals(1,d.steps.size());
        assertTrue(d.steps.get(0).first());assertFalse(d.steps.get(0).last());
        stream.move(55,40,49);stream.move(63,80,51);
        assertEquals(1,d.steps.size());d.complete(true);
        assertEquals(2,d.steps.size());assertEquals(45,d.steps.get(1).x0(),0);
        assertEquals(63,d.steps.get(1).x1(),0);assertFalse(d.steps.get(1).first());
        stream.up(88,92,80);d.complete(true);
        var end=d.steps.get(2);
        assertTrue(end.last());assertEquals(63,end.x0(),0);assertEquals(88,end.x1(),0);
        d.complete(true);assertFalse(stream.active());
    }
    @Test public void oneShotTapAndLongPressKeepTheirDuration() {
        var d=new Device();var s=new DragStream(d);
        s.down(31,20,50);s.move(33,19,80);assertTrue(d.steps.isEmpty());
        s.up(33,19,86);
        var first=d.steps.get(0);assertTrue(first.first() && first.last());assertEquals(55,first.duration());
        assertEquals(31,first.x1(),0);
        s.down(31,20,120);s.up(31,20,690);
        assertEquals(1,d.steps.size());d.complete(true);
        assertEquals(570,d.steps.get(1).duration());d.complete(true);assertFalse(s.active());
    }
    @Test public void cancelReleasesOnlyWherePointerActuallyReached() {
        var d=new Device();var stream=new DragStream(d);
        stream.down(10,15,20);stream.move(50,42,39);stream.move(80,45,59);
        stream.cancel();d.complete(true);
        var last=d.steps.get(1);
        assertFalse(last.first());assertTrue(last.last());
        assertEquals(50,last.x0(),0);assertEquals(50,last.x1(),0);
        d.complete(true);assertFalse(stream.active());
        stream.down(30,40,500);stream.cancel();stream.up(30,40,600);assertEquals(2,d.steps.size());
    }
    @Test public void cancelAndRejectNeverReplayAPress() {
        var d=new Device();var s=new DragStream(d);
        s.down(10,20,50);s.move(30,20,90);s.up(60,20,150);d.complete(false);
        assertFalse(s.active());assertEquals(1,d.steps.size());
        d.accepts=false;s.down(30,20,230);s.up(30,20,250);
        assertFalse(s.active());assertEquals(2,d.steps.size());
    }
    @Test public void abandonedFingerCannotSurviveExpiry() {
        var d=new Device();var s=new DragStream(d);
        s.down(10,20,20);s.move(50,42,60);d.complete(true);s.tick(1200,true);
        assertEquals(1,d.steps.size());s.tick(1260,false);
        assertEquals(2,d.steps.size());assertTrue(d.steps.get(1).last());d.complete(true);
        s.down(9,4,2000);s.move(5,8,14500);s.up(7,9,14502);
        assertFalse(s.active());assertEquals(2,d.steps.size());
    }
    @Test public void quickSwipeAndCloseDoNotLeaveAFingerBehind() {
        var d=new Device();var s=new DragStream(d);
        s.down(42,24,1000);s.up(130,25,1090);
        assertEquals(130,d.steps.get(0).x1(),0);assertTrue(d.steps.get(0).last());
        d.complete(true);s.down(130,25,1200);s.move(110,85,1220);d.complete(true);
        s.tick(5200,true);assertTrue(d.steps.get(2).last());d.complete(true);
        assertFalse(s.active());
    }
}
