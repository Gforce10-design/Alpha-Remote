package kr.local.alpharemote;
import org.junit.Test;
import static org.junit.Assert.*;
import static kr.local.alpharemote.StandbyPolicy.*;
public final class StandbyPolicyTest {
    @Test public void onlyAnExplicitlyEnabledVisibleAndUnlockedHostCanSend(){
        for(int mask=0;mask<64;mask++){
            int state=availability((mask&1)!=0,(mask&2)!=0,(mask&4)==0,(mask&8)!=0,(mask&16)!=0,(mask&32)!=0);
            assertEquals(mask==63,state==READY);
            assertFalse(capture(state,false,false,10000,0));
            assertEquals(mask==63,capture(state,true,false,10000,0));
        }
    }
    @Test public void neverQueuesScreensBehindSlowCapture(){
        assertFalse(capture(READY,true,true,3000,0));
        assertFalse(capture(READY,true,false,SAMPLE_MS-1,SAMPLE_MS));
        assertTrue(capture(READY,true,false,SAMPLE_MS,SAMPLE_MS));
        assertTrue(SAMPLE_MS>=334);
    }
    @Test public void screenOffOrLockTakesPriorityOverNetworkLoss(){
        assertEquals(LOCKED,availability(true,true,true,false,false,false));
        assertEquals(SCREEN_OFF,availability(true,true,false,false,true,false));
        assertEquals(NO_VPN,availability(true,true,false,true,true,false));
        assertEquals(NO_TOUCH,availability(true,true,false,true,false,true));
    }
}
