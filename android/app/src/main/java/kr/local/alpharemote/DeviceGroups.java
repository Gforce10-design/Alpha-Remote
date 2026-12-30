package kr.local.alpharemote;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import static kr.local.alpharemote.HostDiscovery.Computer;

/** The physical registration owns UI preferences. Only route may supply the viewer URL. */
final class DeviceGroups {
    enum Place { AUTO, MAIN, APPS, HIDDEN }
    record Item(Computer primary, Computer route, Place place) {
        boolean paired() { return !primary.id().equals(route.id()); }
    }
    private DeviceGroups() {}

    // These are hints for the collapsible section, never device identities.
    // A responding Alpha Remote host stays visible even if its name looks like an app.
    static boolean service(Computer d) {
        if (d.connectable() || switch(d.issue()) {
            case "password","screen","control","no-display","no-input","not-ready","locked","screen-off","vpn" -> true;
            default -> false;
        }) return false;
        String host=(d.address()==null ? d.name() : DeviceLabels.shortHost(d.address())).toLowerCase(Locale.ROOT);
        return switch (d.platform()) {
            case "android" -> host.matches("(alpha-android|droidpod|minis-android)(-[0-9]+)?");
            case "ios" -> host.matches("(alpha-ios|minis-ios)(-[0-9]+)?");
            case "macos","windows","linux" -> host.matches("nvsync-[a-z0-9][a-z0-9-]*");
            default -> false;
        };
    }

    static List<Item> group(List<Computer> devices, Function<String,Place> preference) {
        var byID = new HashMap<String,Computer>();
        var counts = new HashMap<String,Integer>();
        var links = new HashMap<String,Computer>();
        for (Computer d:devices) {
            byID.put(d.id(),d);
            counts.merge(d.id(),1,Integer::sum);
        }
        for (Computer d:devices) {
            Computer p=byID.get(d.vpnNodeID());
            boolean paused=d.standby() && java.util.Set.of("locked","screen-off","no-input","vpn","not-ready").contains(d.issue());
            if ((!d.connectable() && !paused) || p==null || p.connectable() || p==d || d.vpnNodeID().isEmpty()
                    || !("android".equals(d.platform()) || "ios".equals(d.platform()))
                    || !d.platform().equals(p.platform()) || !p.vpnNodeID().isEmpty()
                    || counts.get(d.id())!=1 || counts.get(p.id())!=1 || service(p)
                    || preference.apply(d.id())!=Place.AUTO || preference.apply(p.id())==Place.APPS) continue;
            // Two independent sharing endpoints must remain distinguishable.
            links.put(p.id(),links.containsKey(p.id()) ? null : d);
        }
        List<Item> result=new ArrayList<>();
        for (Computer d:devices) {
            if (links.get(d.vpnNodeID())==d) continue;
            Computer route=links.get(d.id());
            Place place=preference.apply(d.id());
            if (place==Place.AUTO) place=service(d)?Place.APPS:Place.MAIN;
            result.add(new Item(d,route==null?d:route,place));
        }
        return result;
    }
}
