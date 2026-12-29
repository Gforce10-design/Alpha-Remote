package kr.local.alpharemote;

import static org.junit.Assert.*;
import org.junit.Test;

public final class ShareWindowTapTest {
    private static final ShareWindowTap.Bounds FRONT=new ShareWindowTap.Bounds(5,2560,1600,900,110,1680,1480,16);
    @Test public void acceptOnlyTheEndOfACompleteOutsideTap() {
        var gate=new ShareWindowTap();
        assertFalse(gate.input("down",.15,.45,100,FRONT));
        assertTrue(gate.input("up",.15,.45,155,FRONT));
        assertFalse(gate.input("up",.15,.45,180,FRONT));
        assertFalse(gate.input("down",.95,.50,190,FRONT));
        assertTrue(gate.input("up",.95,.50,190,FRONT));
    }
    @Test public void protectControlsEdgesDragsAndIncompleteEvents() {
        for (double x:new double[]{-1,0,1,1.01,.35,.55,Double.NaN,Double.POSITIVE_INFINITY}) {
            var gate=new ShareWindowTap();
            assertFalse(gate.input("down",x,.5,10,FRONT));
            assertFalse(gate.input("up",x,.5,150,FRONT));
        }
        var gate=new ShareWindowTap();
        gate.input("down",.14,.5,110,FRONT);
        assertFalse(gate.input("up",.54,.5,180,FRONT));
        gate.input("down",.14,.5,210,FRONT);
        assertFalse(gate.input("up",.24,.5,255,FRONT));
        gate.input("down",.1,.5,300,FRONT);
        assertFalse(gate.input("up",.1,.5,1200,FRONT));
        gate.input("down",.1,.5,1300,FRONT);
        gate.input("wheel",.1,.5,1310,FRONT);
        assertFalse(gate.input("up",.1,.5,1330,FRONT));
    }
    @Test public void neverTransferTapsAcrossFocusDisplayOrSessionChanges() {
        for(var changed:new ShareWindowTap.Bounds[]{
            new ShareWindowTap.Bounds(6,2560,1600,900,110,1680,1480,16),
            new ShareWindowTap.Bounds(5,2560,1600,902,110,1682,1480,16),
            new ShareWindowTap.Bounds(5,1600,2560,100,300,1100,2160,16), null}) {
            var gate=new ShareWindowTap();
            gate.input("down",.12,.48,100,FRONT);
            assertFalse(gate.input("up",.12,.48,160,changed));
            gate.input("down",.12,.48,250,FRONT);
            gate.reset();
            assertFalse(gate.input("up",.12,.48,300,FRONT));
        }
    }
}
