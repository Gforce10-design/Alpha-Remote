package kr.local.alpharemote;

import static org.junit.Assert.*;
import org.junit.Test;

public final class DeviceLabelsTest {
    @Test public void modelNamesDoNotDependOnWindowSize() {
        assertEquals("Galaxy S25 Ultra", DeviceLabels.model("SM-S938N"));
        assertEquals("Galaxy S25 Ultra", DeviceLabels.model("sm-s938b/DS"));
        assertEquals("Galaxy Tab S10+", DeviceLabels.model("SM-X820"));
        assertEquals("Pixel 9", DeviceLabels.model(" Pixel 9 "));
        assertEquals("SM-S93", DeviceLabels.model("SM-S93"));
    }

    @Test public void displayLabelsAreSingleLineAndBounded() {
        assertEquals("Study phone", DeviceLabels.clean(" \nStudy\u202ephone\t"));
        assertEquals("", DeviceLabels.clean(null));
        String label = DeviceLabels.clean("태".repeat(47) + "🙋🙂");
        assertEquals(48,label.codePointCount(0,label.length()));
        assertTrue(label.endsWith("🙋"));
    }

    @Test public void distinguishLegacyAndModernMobileHosts() {
        assertEquals("Android 기기", DeviceLabels.remoteKind("android","mobile"));
        assertEquals("Android 태블릿", DeviceLabels.remoteKind("android","tablet"));
        assertEquals("Android 폰", DeviceLabels.remoteKind("android","phone"));
        assertEquals("Mac", DeviceLabels.remoteKind("macos","desktop"));
        assertEquals("iPad", DeviceLabels.remoteKind("ios","tablet"));
        assertEquals("iPhone", DeviceLabels.remoteKind("ios","phone"));
    }
}
