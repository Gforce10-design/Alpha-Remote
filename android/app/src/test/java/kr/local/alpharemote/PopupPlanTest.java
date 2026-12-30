package kr.local.alpharemote;

import org.junit.Test;
import static org.junit.Assert.*;

public class PopupPlanTest {
    private final PopupPlan.Box original=new PopupPlan.Box(11,809,130,2161,1132);
    private PopupPlan plan(int dx,int dy,boolean resize) {
        return PopupPlan.create(original,2800,1752,2,dx,dy,resize);
    }
    private PopupPlan.Box apply(PopupPlan.Box b,PopupPlan.Swipe swipe) {
        int dx=swipe.endX()-swipe.x(),dy=swipe.endY()-swipe.y();
        if(swipe.x()==b.left()+2)return new PopupPlan.Box(b.id(),b.left()+dx,b.top()+dy,b.right(),b.bottom());
        assertEquals(b.right()-2,swipe.x());
        return new PopupPlan.Box(b.id(),b.left(),b.top(),b.right()+dx,b.bottom()+dy);
    }
    @Test public void measuredLeftwardMovementPreservesWindowSize(){
        var p=plan(-160,0,false);
        assertEquals(new PopupPlan.Swipe(811,132,651,132),p.first());
        var half=new PopupPlan.Box(11,649,130,2161,1132);
        assertEquals(new PopupPlan.Swipe(2159,1130,1999,1130),p.second(half));
        assertTrue(p.finished(new PopupPlan.Box(11,649,130,2001,1132)));
        assertFalse(p.finished(half));
    }
    @Test public void measuredBottomRightResizingTakesOneGesture(){
        var source=new PopupPlan.Box(11,809,130,2323,1268);
        var p=PopupPlan.create(source,2800,1752,2,-162,-136,true);
        assertEquals(new PopupPlan.Swipe(2321,1266,2159,1130),p.first());
        assertTrue(p.finished(original));assertNull(p.second(original));
    }
    @Test public void focusOrUnexpectedChangesNeverProduceTheSecondGesture(){
        var p=plan(-160,0,false);
        assertNull(p.second(null));assertNull(p.second(original));
        assertNull(p.second(new PopupPlan.Box(45,649,130,2161,1132)));
        assertNull(p.second(new PopupPlan.Box(11,649,130,2300,1132)));
        assertNull(p.second(new PopupPlan.Box(11,900,130,2161,1132)));
        assertNull(p.second(new PopupPlan.Box(11,100,130,2161,1132)));
    }
    @Test public void positiveAndMixedMovementsHandleRounding(){
        for(int[] v:new int[][]{{110,95},{145,-40},{-115,125},{-90,-30},{0,123}}){
            var p=plan(v[0],v[1],false);
            var a=p.first();
            var half=apply(original,a);
            var b=p.second(half);
            assertNotNull(b);
            var dest=apply(half,b);
            assertTrue(p.finished(dest));
            assertEquals(original.width(),dest.width());assertEquals(original.height(),dest.height());
            assertEquals(809+v[0],dest.left());assertEquals(130+v[1],dest.top());
        }
    }
    @Test public void screenEdgesFullscreenUnknownTargetsAndTinySwipes(){
        assertNull(PopupPlan.create(null,2800,1752,2,20,30,false));
        assertNull(PopupPlan.create(new PopupPlan.Box(11,0,60,2800,1624),2800,1752,2,20,30,false));
        assertNull(PopupPlan.create(new PopupPlan.Box(-1,50,150,1200,1200),2800,1752,2,20,30,false));
        assertNull(plan(3,2,false));
        var p=plan(1200,1300,false);
        assertTrue(p.first().endX()<2800 && p.first().endY()<1624);
    }
    @Test public void aWideSwipeCannotLeaveTheNextGripInsideTheSystemBackArea(){
        var first=plan(-793,0,false);
        var half=apply(original,first.first());
        var moved=apply(half,first.second(half));
        assertTrue(moved.left()>=72);
        assertEquals(original.width(),moved.width());
        var back=PopupPlan.create(moved,2800,1752,2,793,0,false);
        assertTrue(back.second(apply(moved,back.first())).x()>60);
    }
    @Test public void refusesAnUnsafeSecondGripBeforeExpandingTheFirstCorner(){
        var b=new PopupPlan.Box(1,16,130,1530,1268);
        var edges=new PopupPlan.Edges(60,48,60,76);
        assertNull(PopupPlan.create(b,2800,1752,2,350,0,false,edges));
        assertNotNull(PopupPlan.create(b,2800,1752,2,120,20,true,edges));
        var wide=new PopupPlan.Edges(111,60,112,128);
        var plan=PopupPlan.create(original,2800,1752,2,-793,0,false,wide);
        assertTrue(plan.first().endX()>111);
    }
}
