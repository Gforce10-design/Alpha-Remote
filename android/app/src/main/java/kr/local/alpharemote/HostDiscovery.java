package kr.local.alpharemote;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Each foreground discovery session owns its UDP socket and HTTPS requests. */
final class HostDiscovery implements AutoCloseable {
    static final int PORT = 52483;
    static final long MAX_AGE = 23000;
    private static final String PREFIX = "AlphaRemote/1 ";
    private final ConnectivityManager networks;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Semaphore capacity = new Semaphore(3);
    private final Map<URI, Computer> live = new HashMap<>();
    private final Listener listener;
    private volatile DatagramSocket socket;
    private volatile boolean closed;
    private volatile Network activeNetwork;

    record Computer(URI address, String name, String platform, long seen, String deviceType, boolean viewOnly) {
        Computer(URI address, String name, String platform, long seen) {
            this(address, name, platform, seen, "", "ios".equals(platform));
        }
        String kind() {return DeviceLabels.remoteKind(platform,deviceType);}
    }
    interface Listener { void changed(boolean vpn, List<Computer> devices); }

    HostDiscovery(Context context, Listener listener) {
        this.listener = listener;
        networks = context.getSystemService(ConnectivityManager.class);
    }
    void start() { workers.execute(this::listen); }
    @Override public void close() {
        closed = true;
        DatagramSocket current = socket;
        if (current != null) current.close();
        workers.shutdownNow();
    }
    static boolean isTailAddress(InetAddress addr) {
        byte[] b = addr.getAddress();
        return b.length == 4 && b[0] == 100 && (b[1] & 0xc0) == 0x40;
    }
    static URI parse(String packet) {
        if (!packet.startsWith(PREFIX) || packet.length() > 160) return null;
        String authority = packet.substring(PREFIX.length());
        URI uri = HostAddress.parse(authority);
        if (uri == null || !(authority.equals(uri.getHost() + ":7443") ||
                authority.equals(uri.getHost() + ":443"))) return null;
        return uri;
    }
    private InetAddress localAddress(Network vpn) {
        if (vpn == null) return null;
        NetworkCapabilities caps = networks.getNetworkCapabilities(vpn);
        LinkProperties props = networks.getLinkProperties(vpn);
        if (props == null || caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null;
        for (LinkAddress link : props.getLinkAddresses()) {
            if (link.getAddress() instanceof Inet4Address && isTailAddress(link.getAddress())) return link.getAddress();
        }
        return null;
    }
    private void listen() {
        while (!closed) {
            Network vpn = networks.getActiveNetwork();
            InetAddress local = localAddress(vpn);
            if (local == null) {
                reset(null);
                SystemClock.sleep(1800);
                continue;
            }
            try (DatagramSocket incoming = new DatagramSocket(null)) {
                socket = incoming;
                incoming.setReuseAddress(true);
                incoming.bind(new InetSocketAddress(local, PORT));
                incoming.setSoTimeout(1200);
                reset(vpn);
                receive(incoming, vpn, local);
            } catch (IOException | SecurityException e) {
                if (!closed) SystemClock.sleep(1200);
            } finally { socket = null; reset(null); }
        }
    }
    private void reset(Network network) {
        activeNetwork = network;
        main.post(() -> {
            if (closed) return;
            live.clear();
            listener.changed(network != null, new ArrayList<>());
        });
    }
    private void receive(DatagramSocket incoming, Network vpn, InetAddress local) throws IOException {
        byte[] bytes = new byte[192];
        Map<InetAddress, Long> last = new HashMap<>();
        long nextCheck = 0;
        while (!closed) {
            long now = SystemClock.elapsedRealtime();
            if (now >= nextCheck) {
                if (!vpn.equals(networks.getActiveNetwork()) || !local.equals(localAddress(vpn))) return;
                nextCheck = now + 1800;
                last.values().removeIf(t -> now - t > MAX_AGE);
                main.post(() -> {
                    if (!closed && vpn.equals(activeNetwork) &&
                        live.values().removeIf(device -> now - device.seen() > MAX_AGE)) publish();
                });
            }
            DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
            try { incoming.receive(packet); } catch (SocketTimeoutException retry) { continue; }
            InetAddress from = packet.getAddress();
            if (closed || !isTailAddress(from) || from.equals(local)) continue;
            URI uri = parse(new String(bytes,0,packet.getLength(),StandardCharsets.US_ASCII));
            if (uri == null || now - last.getOrDefault(from,-10000L) < 4000 ||
                    (last.size() >= 64 && !last.containsKey(from)) || !capacity.tryAcquire()) continue;
            last.put(from, now);
            try {
                workers.execute(() -> {
                    try {
                        Computer verified = verify(vpn, from, uri);
                        main.post(() -> {
                            if (closed || !vpn.equals(activeNetwork)) return;
                            if (verified != null) live.put(uri, verified);
                            else live.remove(uri);
                            publish();
                        });
                    } finally { capacity.release(); }
                });
            } catch (java.util.concurrent.RejectedExecutionException stopped) { return; }
        }
    }
    private static Computer verify(Network network, InetAddress sender, URI uri) {
        HttpsURLConnection conn = null;
        try {
            // Only a matching VPN source, MagicDNS name, TLS certificate and
            // Alpha Remote response can produce a row. Never send credentials.
            if (!Arrays.asList(network.getAllByName(uri.getHost())).contains(sender)) return null;
            conn = (HttpsURLConnection)network.openConnection(uri.resolve("/api/device").toURL());
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(2800);
            conn.setReadTimeout(2800);
            conn.setUseCaches(false);
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] block = new byte[2048];
                int n;
                while ((n = in.read(block)) != -1) {
                    if (body.size() + n > 32768) return null;
                    body.write(block, 0, n);
                }
                JSONObject data = new JSONObject(body.toString("UTF-8"));
                if (!"alpharemote".equals(data.optString("service")) || !data.optBoolean("ready", false)) return null;
                String platform = data.optString("platform");
                if (!platform.matches("macos|windows|linux|android|ios")) return null;
                String name = data.optString("name").replaceAll("[\\p{Cntrl}\\p{Cf}]", "").trim();
                if (name.isEmpty() || name.length() > 96) name = uri.getHost().split("\\.")[0];
                String type = data.optString("deviceType","");
                if (!type.matches("phone|tablet|desktop|laptop|mobile")) type = "";
                boolean readOnly = "ios".equals(platform) || data.optBoolean("viewOnly","android".equals(platform));
                return new Computer(uri, name, platform, SystemClock.elapsedRealtime(), type, readOnly);
            }
        } catch (Exception unavailable) { return null; }
        finally { if (conn != null) conn.disconnect(); }
    }
    private void publish() {
        List<Computer> list = new ArrayList<>(live.values());
        list.sort((a,b) -> {
            int n = a.name().compareToIgnoreCase(b.name());
            return n != 0 ? n : a.address().compareTo(b.address());
        });
        listener.changed(true,list);
    }
}
