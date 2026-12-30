package kr.local.alpharemote;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
public class WindowAreasTest {
    private final WindowAreas.Area chrome=new WindowAreas.Area(71,true,true,true,3,776,110,2290,1248);
    private final WindowAreas.Area bar=new WindowAreas.Area(72,true,false,false,4,776,110,2290,190);
    private boolean ok(List<WindowAreas.Area> a,int id,int event,int x,int y) {
        return WindowAreas.samePopup(a,id,event,2,x,y,false);
    }
    @Test public void exactSamsungCaptionAndGripAreDistinctFromProtectedButtons() {
        var list=List.of(bar,chrome);
        assertTrue(ok(list,71,72,1530,145));
        assertTrue(ok(list,71,72,2288,1246));
        assertTrue(ok(list,71,72,1550,440));
        assertFalse(ok(list,71,72,2240,146));
        assertFalse(ok(list,71,72,400,440));
        assertFalse(ok(list,71,75,1530,144));
    }
    @Test public void systemDialogsAndUnrelatedOrMissingFocusAreNeverTrusted() {
        var full=new WindowAreas.Area(94,false,false,false,5,0,0,2800,1752);
        var login=new WindowAreas.Area(95,true,true,true,5,1030,312,1820,840);
        assertFalse(ok(List.of(chrome,bar,full),71,72,1400,148));
        assertFalse(ok(List.of(chrome,bar,login),71,72,1400,148));
        assertFalse(ok(List.of(chrome),71,72,1400,148));
        assertFalse(ok(List.of(chrome,bar),-1,72,1400,148));
        assertFalse(ok(List.of(chrome,bar),8,72,1400,148));
    }
}
