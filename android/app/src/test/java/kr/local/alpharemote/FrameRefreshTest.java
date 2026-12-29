package kr.local.alpharemote;
import static org.junit.Assert.*;
import static kr.local.alpharemote.FrameRefresh.Action.*;
import org.junit.Test;

public final class FrameRefreshTest {
    @Test public void disconnectedOrReadyViewerNeverRefreshes() {
        var request=new FrameRefresh(0);
        for (long t=0;t<40000;t+=100) assertEquals(NONE,request.poll(t,false));
    }
    @Test public void anIdleSurfaceIsRefreshedOnlyOnDemand() {
        var request=new FrameRefresh(0);
        request.frame(60);
        assertEquals(REFRESH,request.poll(3250,true));
        assertEquals(NONE,request.poll(3300,true));
        request.frame(3360);
        assertEquals(NONE,request.poll(3400,false));
        assertEquals(NONE,request.poll(4600,false));
        assertEquals(REFRESH,request.poll(4750,true));
    }
    @Test public void liveMotionOnlyRequestsASyncFrame() {
        var request=new FrameRefresh(0);
        for (long t=10;t<5000;t+=17) {
            request.frame(t);
            assertNotEquals(REFRESH,request.poll(t+5,true));
        }
    }
    @Test public void joiningWhileMotionStopsDoesNotWaitForever() {
        var request=new FrameRefresh(1000);
        request.frame(1180);
        assertEquals(SYNC,request.poll(1200,true));
        assertEquals(NONE,request.poll(1300,true));
        assertEquals(REFRESH,request.poll(1500,true));
        assertEquals(NONE,request.poll(1600,false));
    }
    @Test public void stormsAreBoundedEvenWhenKeyframeIsStillMissing() {
        var request=new FrameRefresh(0);
        int refreshed=0;
        for(int i=0;i<=5000;i+=5)if(request.poll(i,true)==REFRESH)refreshed++;
        assertTrue(refreshed>=2 && refreshed<=6);
    }
}
