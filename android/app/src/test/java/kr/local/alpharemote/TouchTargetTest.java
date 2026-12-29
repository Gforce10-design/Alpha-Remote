package kr.local.alpharemote;

import static org.junit.Assert.*;
import org.junit.Test;

public final class TouchTargetTest {
    private static final String SELF="kr.local.alpharemote";
    private final TouchTarget gate = new TouchTarget();
    @Test public void laggingShareWindowDoesNotEraseDestinationEvent() {
        gate.window(SELF,41,SELF);
        assertFalse(gate.canTouch(true));
        assertFalse(gate.canTouch(false));
        gate.window("org.example.clock",43,SELF);
        // Focus was already announced but the secure window is still being animated.
        assertFalse(gate.canTouch(true));
        assertTrue(gate.canTouch(false));
        for (int i=0;i<8;i++) {
            assertFalse(gate.window("org.example.clock",43,SELF));
            assertTrue(gate.canTouch(false));
        }
        assertTrue(gate.window("org.example.editor",44,SELF));
        assertTrue(gate.canTouch(false));
    }
    @Test public void failClosedBeforeFocusAndAfterSensitiveTransitions() {
        assertFalse(gate.canTouch(false));
        for (String app:new String[]{SELF,"com.android.systemui","com.android.settings",
                "com.android.permissioncontroller","com.android.packageinstaller","com.example.credential",
                "com.example.keyguard","app.droidpod","", "android",null}) {
            gate.window("org.example.clock",2,SELF);
            assertTrue(gate.canTouch(false));
            assertTrue(gate.window(app,3,SELF));
            assertFalse(gate.canTouch(false));
            assertFalse(gate.canTouch(true));
        }
    }
    @Test public void interruptedOrChangedWindowCancelsThePress() {
        assertTrue(gate.window("org.example.clock",1,SELF));
        assertTrue(gate.window("org.example.clock",2,SELF));
        assertTrue(gate.window("org.example.editor",2,SELF));
        assertTrue(gate.window("org.example.editor",-1,SELF));
        assertTrue(gate.window("org.example.editor",-1,SELF));
        gate.block();
        assertFalse(gate.canTouch(false));
    }
}
