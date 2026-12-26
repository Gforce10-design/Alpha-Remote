package kr.local.cokacviewer;

import static org.junit.Assert.*;
import org.junit.Test;

public final class HostAddressTest {
    @Test public void normalizesHostnames() {
        assertEquals("https://my-mac.demo.ts.net:7443/", HostAddress.parse(" MY-MAC.demo.ts.net ").toString());
        assertEquals("https://my-mac.demo.ts.net:7443/", HostAddress.parse("https://my-mac.demo.ts.net:7443/").toString());
        assertEquals("https://mac.demo.ts.net/", HostAddress.parse("mac.demo.ts.net:443").toString());
    }

    @Test public void acceptsOnlyHttpsTailnetOrigins() {
        for (String input : new String[]{"", "http://mac.tail.ts.net", "a.ts.net", "mac.test.ts.net:65536",
            "mac.test.ts.net:0", "mac.test.ts.net.e.invalid", "mac.test.ts.net/other",
            "mac.test.ts.net?query=1", "example@mac.test.ts.net", "file:///tmp/", "localhost:7443"}) {
            assertNull(input, HostAddress.parse(input));
        }
    }
}
