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
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.json.JSONArray;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Each foreground discovery session owns its UDP socket and HTTPS requests. */
final class HostDiscovery implements AutoCloseable {
    static final int PORT = 52483;
    static final long MAX_AGE = 23000;
    private static final String PREFIX = "AlphaRemote/1 ";
    private final ConnectivityManager networks;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(6);
    private final ScheduledExecutorService directory = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean authorizing = new AtomicBoolean();
    private final Semaphore capacity = new Semaphore(3);
    private final Map<URI, Computer> live = new HashMap<>();
    private final Map<String, Entry> registered = new HashMap<>();
    private final Map<String, Computer> results = new HashMap<>();
    private final Map<String, Entry> inFlight = new HashMap<>();
    private final Listener listener;
    private final String folder;
    private volatile DatagramSocket socket;
    private volatile boolean closed;
    private volatile Network activeNetwork;
    private volatile InetAddress activeAddress;
    private boolean observedNetwork;
    private volatile long routeEpoch;
    private volatile String directoryState = "connecting";
    private String registeredAs = "";

    record Computer(URI address, String name, String platform, long seen, String deviceType, boolean viewOnly,
                    String issue, String id, String vpnNodeID, boolean standby) {
        Computer(URI address, String name, String platform, long seen, String deviceType, boolean viewOnly,
                 String issue, String id, String vpnNodeID) {
            this(address,name,platform,seen,deviceType,viewOnly,issue,id,vpnNodeID,false);
        }
        Computer(URI address, String name, String platform, long seen, String deviceType, boolean viewOnly,
                 String issue, String id) {
            this(address,name,platform,seen,deviceType,viewOnly,issue,id,"");
        }
        Computer {
            if ("ios".equals(platform)) viewOnly = true;
            if (address == null && issue.isEmpty()) issue = "no-address";
        }
        Computer(URI address, String name, String platform, long seen, String deviceType, boolean viewOnly) {
            this(address, name, platform, seen, deviceType, viewOnly, "", address.toString());
        }
        Computer(URI address, String name, String platform, long seen) {
            this(address, name, platform, seen, "", "ios".equals(platform));
        }
        boolean connectable() {return address!=null && issue.isEmpty();}
        int rank() {
            return connectable() ? (viewOnly ? 1 : 0) :
                    ("offline".equals(issue) || "expired".equals(issue)) ? 3 : 2;
        }
        String kind() {return DeviceLabels.remoteKind(platform,deviceType);}
    }
    private record Entry(String id, URI address, String name, String platform, String ip, String reason) {
        Computer unavailable(String issue) {
            return new Computer(address,name,platform,SystemClock.elapsedRealtime(),"",false,issue,id);
        }
    }
    interface Listener { void changed(boolean vpn, List<Computer> devices, String source, String registeredAs); }

    HostDiscovery(Context context, Listener listener) {
        this.listener = listener;
        networks = context.getSystemService(ConnectivityManager.class);
        folder = context.getNoBackupFilesDir().getAbsolutePath()+"/alpha-node";
    }
    void start() {
        workers.execute(this::listen);
        directory.scheduleWithFixedDelay(() -> readDirectory(false,null),8,8,TimeUnit.SECONDS);
    }
    void authorize(Consumer<String> open) {
        if (!closed && authorizing.compareAndSet(false,true))
            directory.execute(() -> readDirectory(true,open));
    }
    @Override public void close() {
        closed = true;
        DatagramSocket current = socket;
        if (current != null) current.close();
        directory.shutdownNow();
        workers.shutdownNow();
    }
    private boolean current(Network vpn) {
        return !closed && vpn != null && vpn.equals(activeNetwork) && vpn.equals(networks.getActiveNetwork());
    }
    private void readDirectory(boolean interactive, Consumer<String> open) {
        Network vpn = activeNetwork;
        long epoch = routeEpoch;
        String link = "";
        try {
            InetAddress local = localAddress(vpn);
            if (!current(vpn) || local==null) return;
            byte[] bytes = ShareEngine.directory(folder,local.getHostAddress(),interactive);
            if (bytes==null) throw new IOException();
            JSONObject data = new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            String state = data.getString("state");
            if (interactive && ("login".equals(state)||"connecting".equals(state)))
                link = ShareEngine.directoryLogin();
            main.post(() -> { if (epoch==routeEpoch && current(vpn)) merge(vpn,state,data); });
        } catch (Exception ignored) {
            main.post(() -> { if (epoch==routeEpoch && current(vpn)) merge(vpn,"error",new JSONObject()); });
        } finally {
            if (interactive) {
                String url=link;
                authorizing.set(false);
                main.post(() -> { if(!closed) open.accept(epoch==routeEpoch && current(vpn) ? url : ""); });
            }
        }
    }
    private void merge(Network vpn, String state, JSONObject data) {
        directoryState=state;
        registeredAs=DeviceLabels.clean(data.optString("local"));
        if (!"linked".equals(state)) {
            registered.clear(); results.clear(); inFlight.clear();
            if ("account".equals(state)) live.clear();
            publish();
            return;
        }
        live.clear();
        Map<String,Entry> updated = new HashMap<>();
        JSONArray nodes = data.optJSONArray("devices");
        for (int i=0; nodes!=null && i<nodes.length(); ++i) {
            JSONObject d=nodes.optJSONObject(i);
            if (d==null || d.optString("id").isEmpty()) continue;
            String id=d.optString("id");
            Entry next=new Entry(id,HostAddress.parse(d.optString("dns")),DeviceLabels.clean(d.optString("name")),
                d.optString("platform"),d.optString("ip"),d.optString("reason"));
            Entry last=registered.get(id);
            // Keep an object's identity only as long as its routing and state remain identical.
            if (next.equals(last)) next=last;
            else { results.remove(id); inFlight.remove(id); }
            updated.put(id,next);
        }
        registered.clear(); registered.putAll(updated);
        results.keySet().retainAll(updated.keySet());
        inFlight.keySet().retainAll(updated.keySet());
        for (Entry e : updated.values()) {
            if(!e.reason.isEmpty() || e.address==null || e.ip.isEmpty()) {
                results.put(e.id,e.unavailable(e.reason.isEmpty() ? "no-address" : e.reason));
                continue;
            }
            if (!results.containsKey(e.id)) results.put(e.id,e.unavailable("checking"));
            if (inFlight.putIfAbsent(e.id,e)!=null) continue;
            workers.execute(() -> {
                Computer result = verify(vpn,e);
                main.post(() -> {
                    if (!current(vpn) || registered.get(e.id)!=e) return;
                    inFlight.remove(e.id);
                    results.put(e.id,result);
                    publish();
                });
            });
        }
        publish();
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
    static String activeVPN(Context context) {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return "";
        Network active = cm.getActiveNetwork();
        InetAddress address = localAddress(cm, active);
        return address != null && active.equals(cm.getActiveNetwork()) ? address.getHostAddress() : "";
    }
    private InetAddress localAddress(Network vpn) { return localAddress(networks, vpn); }
    private static InetAddress localAddress(ConnectivityManager networks, Network vpn) {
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
            observe(local==null ? null : vpn,local);
            if (local == null) {
                SystemClock.sleep(1800);
                continue;
            }
            try (DatagramSocket incoming = new DatagramSocket(null)) {
                socket = incoming;
                incoming.setReuseAddress(true);
                incoming.bind(new InetSocketAddress(local, PORT));
                incoming.setSoTimeout(1200);
                receive(incoming, vpn, local,routeEpoch);
            } catch (IOException | SecurityException e) {
                if (!closed) SystemClock.sleep(1200);
            } finally { socket = null; }
        }
    }
    // The directory remains usable even if another process owns the legacy announcement port.
    private void observe(Network network, InetAddress local) {
        if (observedNetwork && java.util.Objects.equals(activeNetwork,network)
                && java.util.Objects.equals(activeAddress,local)) return;
        observedNetwork=true;
        long epoch=++routeEpoch;
        activeNetwork = network;
        activeAddress = local;
        main.post(() -> {
            if (closed || epoch!=routeEpoch) return;
            live.clear(); registered.clear(); results.clear(); inFlight.clear();
            directoryState = network == null ? "vpn" : "connecting";
            registeredAs = "";
            listener.changed(network != null, new ArrayList<>(),directoryState,registeredAs);
            if (network!=null) directory.execute(() -> readDirectory(false,null));
        });
    }
    private void receive(DatagramSocket incoming, Network vpn, InetAddress local, long epoch) throws IOException {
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
            if (closed || !isTailAddress(from) || from.equals(local) ||
                    "linked".equals(directoryState) || "account".equals(directoryState)) continue;
            URI uri = parse(new String(bytes,0,packet.getLength(),StandardCharsets.US_ASCII));
            if (uri == null || now - last.getOrDefault(from,-10000L) < 4000 ||
                    (last.size() >= 64 && !last.containsKey(from)) || !capacity.tryAcquire()) continue;
            last.put(from, now);
            try {
                workers.execute(() -> {
                    try {
                        Computer verified = verify(vpn, new Entry(uri.toString(),uri,DeviceLabels.shortHost(uri),
                            "",from.getHostAddress(),""));
                        main.post(() -> {
                            if (epoch!=routeEpoch || !current(vpn) || "linked".equals(directoryState) || "account".equals(directoryState)) return;
                            if (verified.connectable()) live.put(uri, verified);
                            else live.remove(uri);
                            publish();
                        });
                    } finally { capacity.release(); }
                });
            } catch (java.util.concurrent.RejectedExecutionException stopped) { return; }
        }
    }
    private static Computer verify(Network network, Entry entry) {
        HttpsURLConnection conn = null;
        URI uri = entry.address;
        try {
            // The address is supplied by our own Tailscale status or a verified
            // announcement. Resolve through this VPN and never send credentials.
            if (!entry.ip.matches("100\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}")) return entry.unavailable("no-address");
            InetAddress sender = InetAddress.getByName(entry.ip);
            if (!isTailAddress(sender) || !Arrays.asList(network.getAllByName(uri.getHost())).contains(sender))
                return entry.unavailable("lookup");
            conn = (HttpsURLConnection)network.openConnection(uri.resolve("/api/device").toURL());
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(2800);
            conn.setReadTimeout(2800);
            conn.setUseCaches(false);
            int status=conn.getResponseCode();
            if (status != 200) return entry.unavailable(DeviceAvailability.http(status));
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] block = new byte[2048];
                int n;
                while ((n = in.read(block)) != -1) {
                    if (body.size() + n > 32768) return entry.unavailable("invalid");
                    body.write(block, 0, n);
                }
                JSONObject data=new JSONObject(body.toString("UTF-8"));
                if (entry.platform.isEmpty() || !entry.platform.equals(data.optString("platform"))) data.remove("vpnNodeID");
                Computer verified=device(uri,entry.id,entry.name,data);
                return "invalid".equals(verified.issue()) ? entry.unavailable("invalid") : verified;
            }
        } catch (org.json.JSONException invalid) { return entry.unavailable("invalid"); }
        catch (Exception unavailable) { return entry.unavailable(DeviceAvailability.failure(unavailable)); }
        finally { if (conn != null) conn.disconnect(); }
    }
    static Computer device(URI uri,String id,String fallback,JSONObject data) {
        String platform = data.optString("platform");
        if (!"alpharemote".equals(data.optString("service")) || !platform.matches("macos|windows|linux|android|ios"))
            return new Computer(uri,fallback,"",SystemClock.elapsedRealtime(),"",false,"invalid",id);
        String name = DeviceLabels.clean(data.optString("name"));
        if (name.isEmpty()) name = fallback;
        String type = data.optString("deviceType","");
        if (!type.matches("phone|tablet|desktop|laptop|mobile")) type = "";
        boolean readOnly = "ios".equals(platform) || ("android".equals(platform) ?
            !Boolean.FALSE.equals(data.opt("viewOnly")) : Boolean.TRUE.equals(data.opt("viewOnly")));
        String issue = Boolean.TRUE.equals(data.opt("ready")) ? "" : DeviceAvailability.hostReason(data.optString("reason"));
        String companion=data.opt("vpnNodeID") instanceof String value && value.length()<=128 ? value : "";
        boolean standby="android".equals(platform) && !readOnly && Boolean.TRUE.equals(data.opt("standby"));
        return new Computer(uri,name,platform,SystemClock.elapsedRealtime(),type,readOnly,issue,id,companion,standby);
    }
    private void publish() {
        boolean roster="linked".equals(directoryState);
        List<Computer> list = new ArrayList<>(roster ? results.values() : live.values());
        list.sort((a,b) -> {
            int rank=Integer.compare(a.rank(),b.rank());
            if(rank!=0) return rank;
            int n = a.name().compareToIgnoreCase(b.name());
            return n != 0 ? n : a.id().compareTo(b.id());
        });
        listener.changed(activeNetwork!=null,list,directoryState,registeredAs);
    }
}
