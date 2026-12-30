package kr.local.alpharemote;

import java.net.URI;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;
import static kr.local.alpharemote.DeviceGroups.Place.*;

public class DeviceGroupsTest {
    static HostDiscovery.Computer node(String id, String os, String issue, String vpn) {
        return new HostDiscovery.Computer(URI.create("https://"+id+".demo.ts.net:7443/"),
            "Office",os,1L,"",false,issue,id,vpn);
    }
    @Test public void nineRegistrationsBecomeFiveDevicesAndFourExtras() {
        var all=List.of(node("desk","macos","",""),node("studio","macos","screen",""),
            node("work","linux","password",""),node("pc","windows","timeout",""),
            node("phone","android","unreachable",""),node("alpha-android-1","android","offline",""),
            node("droidpod","android","unreachable",""),node("minis-android","android","offline",""),
            node("nvsync-office","macos","offline",""));
        var result=DeviceGroups.group(all,id -> AUTO);
        assertEquals(5,result.stream().filter(r->r.place()==MAIN).count());
        assertEquals(4,result.stream().filter(r->r.place()==APPS).count());
        assertEquals(9,result.size());
    }
    @Test public void oneVerifiedRouteKeepsPhysicalKeyAndActualTarget() {
        var phone=node("phone","android","timeout","");
        var sameName=node("second","android","timeout","");
        var share=node("alpha-android-1","android","","phone");
        var all=List.of(phone,share,sameName);
        var rows=DeviceGroups.group(all,id->AUTO);
        assertEquals(2,rows.size());
        var row=rows.stream().filter(r->r.primary()==phone).findFirst().orElseThrow();
        assertSame(share,row.route());
        assertEquals(MAIN,row.place());
        assertEquals(1,DeviceGroups.group(all,id->id.equals("phone")?HIDDEN:AUTO)
            .stream().filter(r->r.place()==HIDDEN).count());
        assertEquals(3,DeviceGroups.group(all,id->id.equals(share.id())?MAIN:AUTO).size());
    }
    @Test public void conflictsAndUnavailableHintsNeverSwallowAnotherRoute() {
        var phone=node("phone","android","timeout","");
        var share=node("alpha-android","android","","phone");
        for(var other:List.of(node("phone","android","",""),node("phone","linux","unreachable",""),
                node("phone","ios","offline",""),node("not-phone","android","timeout",""))) {
            assertEquals(2,DeviceGroups.group(List.of(other,share),id->AUTO).size());
        }
        assertEquals(3,DeviceGroups.group(List.of(phone,share,node("alpha-android-2","android","","phone")),id->AUTO).size());
        assertEquals(2,DeviceGroups.group(List.of(phone,node("alpha-android","android","offline","phone")),id->AUTO).size());
        assertEquals(MAIN,DeviceGroups.group(List.of(share),id->AUTO).get(0).place());
    }
    @Test public void overridesAndLookalikeNames() {
        var items=List.of(node("droidpod","android","offline",""),node("alpha-android-work","android","offline",""),
            node("droidpod","windows","timeout",""),node("minis-android-old","android","offline",""));
        assertEquals(3,DeviceGroups.group(items,id->AUTO).stream().filter(r->r.place()==MAIN).count());
        var app=items.get(0);
        for(var place:List.of(MAIN,APPS,HIDDEN))
            assertEquals(place,DeviceGroups.group(List.of(app),id->place).get(0).place());
        assertEquals(APPS,DeviceGroups.group(List.of(app),id->AUTO).get(0).place());
    }
    @Test public void suspendedStandbyKeepsOneDisabledRowAndAnExplanation() {
        var phone=node("phone","android","timeout","");
        for(String state:List.of("locked","screen-off","no-input","vpn","not-ready")){
            var paused=new HostDiscovery.Computer(URI.create("https://host.demo.ts.net:7443/"),
                "Tablet","android",10,"tablet",false,state,"alpha-android","phone",true);
            var rows=DeviceGroups.group(List.of(phone,paused),id->AUTO);
            assertEquals(1,rows.size());
            var row=rows.get(0);
            assertSame(phone,row.primary());
            assertSame(paused,row.route());
            assertFalse(row.route().connectable());
            assertFalse(DeviceAvailability.message(state).isEmpty());
        }
        assertEquals(2,DeviceGroups.group(List.of(phone,node("alpha-android","android","not-ready","phone")),id->AUTO).size());
    }
}
