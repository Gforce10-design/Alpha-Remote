package kr.local.alpharemote;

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

    @Test public void discoveryOnlyAcceptsCanonicalAlphaAnnouncements() throws Exception {
        assertEquals("https://desktop.example.ts.net:7443/", HostDiscovery.parse("AlphaRemote/1 desktop.example.ts.net:7443").toString());
        assertEquals("https://desktop.example.ts.net/", HostDiscovery.parse("AlphaRemote/1 desktop.example.ts.net:443").toString());
        for (String body : new String[] {"", "AlphaRemote/1 desktop.example.ts.net", "AlphaRemote/1 desktop.example.ts.net:8443",
                "AlphaRemote/1 desktop.example.ts.net:7443/", "AlphaRemote/1 desktop.example.ts.net:7443?x=1",
                "AlphaRemote/1 localhost:7443", "AlphaRemote/1 a.b.ts.net.invalid:7443", "AlphaRemote/1 foo@a.b.ts.net:7443"}) {
            assertNull(HostDiscovery.parse(body));
        }
        assertTrue(HostDiscovery.isTailAddress(java.net.InetAddress.getByName("100.64.0.1")));
        assertTrue(HostDiscovery.isTailAddress(java.net.InetAddress.getByName("100.127.255.254")));
        assertFalse(HostDiscovery.isTailAddress(java.net.InetAddress.getByName("100.128.0.1")));
        assertFalse(HostDiscovery.isTailAddress(java.net.InetAddress.getByName("100.63.0.1")));
        assertFalse(HostDiscovery.isTailAddress(java.net.InetAddress.getByName("127.0.0.1")));
    }
}
