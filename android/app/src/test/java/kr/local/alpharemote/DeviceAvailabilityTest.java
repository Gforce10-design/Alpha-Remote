package kr.local.alpharemote;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DeviceAvailabilityTest {
    @Test public void unreachableOnlineIsNotOffline() {
        assertEquals("timeout", DeviceAvailability.failure(new SocketTimeoutException()));
        assertEquals("lookup", DeviceAvailability.failure(new UnknownHostException()));
        assertEquals("certificate", DeviceAvailability.failure(new SSLHandshakeException("fixture")));
        assertEquals("denied", DeviceAvailability.http(403));
        assertEquals("ended", DeviceAvailability.http(410));
        assertEquals("invalid", DeviceAvailability.http(404));
        assertEquals("not-ready", DeviceAvailability.hostReason("arbitrary message"));
        assertEquals("password", DeviceAvailability.hostReason("password"));
    }
    @Test public void onlyVerifiedTargetsConnect() {
        var address = HostAddress.parse("example.example.ts.net");
        var ios = new HostDiscovery.Computer(address,"Phone","ios",0,"phone",false);
        var unknown = new HostDiscovery.Computer(null,"Unknown","linux",0,"",false,"no-address","uid");
        var down = new HostDiscovery.Computer(address,"Remote","android",0,"tablet",false,"offline","id");
        assertTrue(ios.connectable());
        assertTrue(ios.viewOnly());
        assertFalse(down.connectable());
        assertFalse(unknown.connectable());
        assertTrue(ios.rank() < down.rank());
        assertEquals("원격 비밀번호 설정 필요", DeviceAvailability.message("password"));
        assertFalse(DeviceAvailability.message("unreachable").contains("미설치"));
    }
    @Test public void favoriteDoesNotOverrideReadiness() {
        assertTrue(DeviceAvailability.compare(0,false,0,2,true,5)<0);
        assertTrue(DeviceAvailability.compare(0,true,0,0,false,5)<0);
        assertTrue(DeviceAvailability.compare(0,false,7,0,false,5)<0);
        assertEquals(0,DeviceAvailability.compare(0,true,5,0,true,5));
    }
}
