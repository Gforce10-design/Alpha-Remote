package kr.local.alpharemote;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Instrumentation;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** A separate test APK drives the installed, non-debuggable local viewer. */
public final class MobileTest extends Instrumentation {
    private static final String ORIGIN = "https://mobile.test/";
    private boolean shareSetup;
    private boolean external;
    private boolean realTime;
    private boolean syntheticVideo;
    private boolean sandboxTransport;
    private String preview;
    private static native int testTransport(String testDir);
    private Display second;
    private String externalMetrics;
    private String platform = "macos";
    private WebView web;
    private static String read(InputStream input) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int size;
            while ((size = in.read(chunk)) >= 0) buf.write(chunk, 0, size);
            return buf.toString("UTF-8");
        }
    }
    private WebView find(View root) {
        if (root instanceof WebView view) return view;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView found = find(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
    private String js(String expression) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        runOnMainSync(() -> web.evaluateJavascript(expression, result::complete));
        return result.get(3, TimeUnit.SECONDS);
    }
    private void check(String label, String condition) throws Exception {
        long until = SystemClock.uptimeMillis() + 12000;
        do {
            if ("true".equals(js("Boolean(" + condition + ")"))) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        String state = js("[!!window.testPeer,window.testPeer?.error,window.testPeer?.pc?.connectionState," +
            "window.testPeer?.opened,document.getElementById('screen')?.currentTime," +
            "window.testPeer?.keys?.length,document.activeElement?.id]");
        throw new AssertionError(label + " " + state);
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        shareSetup = args != null && "yes".equals(args.getString("checkShareSetup"));
        external = args != null && "yes".equals(args.getString("secondaryDisplay"));
        realTime = args != null && "yes".equals(args.getString("fiveMinutes"));
        syntheticVideo = args != null && "yes".equals(args.getString("syntheticVideo"));
        sandboxTransport = args != null && "yes".equals(args.getString("sandboxTransport"));
        if (args != null) {
            preview = args.getString("routePreview");
            String choice = args.getString("targetPlatform", "macos");
            if ("windows".equals(choice) || "linux".equals(choice)) platform = choice;
        }
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        if (shareSetup) {
            try {
                String state = checkSetup();
                result.putString("setup", state);
                finish("login".equals(state) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
            } catch (Throwable problem) {
                result.putString("setup","test-error " + problem.getClass().getSimpleName());
                finish(Activity.RESULT_CANCELED,result);
            }
            return;
        }
        try {
            if (preview != null) {
                routePreview("duplicate".equals(preview), "login".equals(preview));
                result.putString("mobile", "PASS - device direction, identity, mode and stable rows");
            } else if (sandboxTransport) {
                System.loadLibrary("alphatest");
                var folder = Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "media-check");
                var sample = folder.resolve("AlphaSynthetic.avc");
                try {
                    new AndroidVideoFixture().create(sample.toFile());
                    int code = testTransport(folder.toString());
                    if (code != 1) throw new AssertionError("transport check " + code);
                    result.putString("mobile", "PASS - app sandbox, private HTTPS, WebRTC H264 90/90 matched, return tap, logout");
                } finally {
                    Files.deleteIfExists(sample);
                    Files.deleteIfExists(folder);
                }
            } else if (syntheticVideo) {
                result.putString("mobile", AndroidVideoFixture.render(getTargetContext()));
            } else if (realTime) {
                result.putString("mobile", checkRealTime());
            } else if (external) {
                checkExternalDisplay();
                result.putString("mobile", "PASS - " + platform + " " + externalMetrics + " F8+4, touch shortcut and same video session");
            } else {
                exercise();
                result.putString("mobile", "PASS - " + platform + " devices, login duration, video, F8+4, touch shortcut, resize, focus, background/resume, close and reopen");
            }
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("mobile", "FAIL - " + failure.getClass().getSimpleName() + " " + failure.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    // Visible only in the instrumentation APK. No session, registered device
    // or permission is needed to exercise the real discovery UI.
    private void routePreview(boolean duplicate, boolean login) throws Exception {
        android.content.SharedPreferences labels =
            getTargetContext().getSharedPreferences("device_labels", android.content.Context.MODE_PRIVATE);
        String original = labels.getString("local_display_name", null);
        boolean tablet = DeviceLabels.tablet(getTargetContext());
        String owner = tablet ? "Galaxy Tab S10+" : "Galaxy S25 Ultra";
        String target = tablet ? "Galaxy S25 Ultra" : "Galaxy Tab S10+";
        labels.edit().putString("local_display_name", owner).commit();
        Activity activity = null;
        try {
            MainActivity launch = (MainActivity)startActivitySync(
                new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            activity = launch;
            waitForIdleSync();
            runOnMainSync(() -> {
                launch.stopDiscovery();
                HostDiscovery.Computer mac = new HostDiscovery.Computer(
                    URI.create("https://studio.demo.ts.net:7443/"), "Mac Studio", "macos", 1L,"desktop",false);
                HostDiscovery.Computer remote = new HostDiscovery.Computer(
                    URI.create("https://alpha-android.demo.ts.net:7443/"),target, "android", 2L,
                    tablet ? "phone" : "tablet",false);
                HostDiscovery.Computer readonly = new HostDiscovery.Computer(
                    URI.create("https://alpha-ios.demo.ts.net:7443/"),"iPad Air","ios",3L,"tablet",true);
                HostDiscovery.Computer twin = new HostDiscovery.Computer(
                    URI.create("https://alpha-android-1.demo.ts.net:7443/"),target,"android",4L,
                    remote.deviceType(),true);
                java.util.List<HostDiscovery.Computer> data = duplicate ?
                    java.util.Arrays.asList(mac,remote,twin,readonly) : java.util.Arrays.asList(mac,remote,readonly);
                launch.renderHosts(true,data);
                ViewGroup list = launch.findViewById(R.id.devices);
                if (list.getChildCount()!=data.size()) throw new AssertionError("visible route count");
                View row = list.getChildAt(1);
                if (!target.contentEquals(((android.widget.TextView)row.findViewById(R.id.deviceName)).getText()))
                    throw new AssertionError("wrong remote device");
                String route = ((android.widget.TextView)row.findViewById(R.id.deviceRoute)).getText().toString();
                if (!route.contains(DeviceLabels.role(launch)) || !route.contains(remote.kind()) || !route.contains("→"))
                    throw new AssertionError("missing direction");
                if (!"보기 전용".contentEquals(((android.widget.TextView)list.getChildAt(data.size()-1)
                        .findViewById(R.id.deviceAction)).getText())) throw new AssertionError("view-only mode");
                if (duplicate && !"alpha-android-1".contentEquals(((android.widget.TextView)list.getChildAt(2)
                        .findViewById(R.id.deviceHint)).getText())) throw new AssertionError("identical device names");
                java.util.List<HostDiscovery.Computer> next = new java.util.ArrayList<>(data);
                next.set(1,new HostDiscovery.Computer(remote.address(),remote.name(),"android",8000L,
                    remote.deviceType(),remote.viewOnly()));
                launch.renderHosts(true,next);
                if (list.getChildAt(1)!=row) throw new AssertionError("heartbeat replaced target");
                DeviceList separate = new DeviceList(launch.findViewById(R.id.form),
                    (origin,name,readOnly) -> {}, () -> {});
                separate.render(true, data, remote.address());
                if (list.getChildCount()!=data.size()-1)
                    throw new AssertionError("this device offered as its own destination");
                separate.render(true,data,null);
                if (list.getChildCount()!=data.size())
                    throw new AssertionError("missing distinct host");
                launch.renderSharing(true,false);
                if (!launch.findViewById(R.id.stopSharing).isShown() ||
                    !((android.widget.TextView)launch.findViewById(R.id.sharingInfo)).getText().toString()
                         .contains(launch.getString(R.string.watch_mode))) throw new AssertionError("active view-only status");
                launch.renderSharing(true,true);
                if (!((android.widget.TextView)launch.findViewById(R.id.sharingInfo)).getText().toString()
                        .contains(launch.getString(R.string.touch_mode))) throw new AssertionError("active control status");
                if (!"sharing".equals(preview)) {
                    launch.renderSharing(false,false);
                    if (launch.findViewById(R.id.sharingBanner).isShown())
                        throw new AssertionError("stale sharing status");
                }
            });
            if (login) {
                runOnMainSync(launch::finish);
                waitForIdleSync();
                SystemClock.sleep(800);
                activity = openFixture();
                check("source and target",
                    "document.getElementById('authSource').textContent.includes('이 ') && " +
                    "document.getElementById('authTarget').textContent==='Mac Studio' && " +
                    "document.getElementById('authHost').textContent.includes('mobile.test')");
                runOnMainSync(() -> web.clearFocus());
            }
            Bundle notice = new Bundle();
            notice.putString("fixture","route-ready");
            sendStatus(7,notice);
            SystemClock.sleep(6500);
        } finally {
            if (activity!=null) runOnMainSync(activity::finish);
            labels.edit().putString("local_display_name", original).commit();
        }
    }

    private void suspendViewer(Activity activity, long milliseconds) throws Exception {
        ActivityMonitor monitor = addMonitor(ShareActivity.class.getName(), null, false);
        runOnMainSync(() -> activity.startActivity(new Intent(activity, ShareActivity.class)));
        Activity other = waitForMonitorWithTimeout(monitor, 7000);
        removeMonitor(monitor);
        if (other==null) throw new AssertionError("cover activity missing");
        SystemClock.sleep(milliseconds);
        runOnMainSync(() -> {
            if (((MainActivity)activity).getLifecycle().getCurrentState() != androidx.lifecycle.Lifecycle.State.CREATED)
                throw new AssertionError("viewer did not stop");
            if (ScreenShareService.running || ScreenShareService.controlling)
                throw new AssertionError("sharing must be opt-in");
            other.finish();
        });
    }
    private String checkRealTime() throws Exception {
        Activity a = openFixture();
        try {
            js("document.getElementById('loginSeconds').value='300';" +
               "document.getElementById('authToken').value='synthetic-only';" +
               "document.getElementById('authSubmit').click()");
            check("real clock session", "testPeer.opened && testPeer.seconds===300 && testPeer.logins===1 && document.getElementById('screen').currentTime>0");
            long start = SystemClock.elapsedRealtime();
            js("window.resumed=false;window.addEventListener('alpha-resumed',()=>{window.resumed=true})");
            suspendViewer(a,132000);
            check("return before deadline","window.resumed && testPeer.logins===1 && testPeer.signedIn && document.getElementById('connection').hidden");
            check("video after 2 minutes","!document.getElementById('screen').paused && document.getElementById('screen').currentTime>0");
            long resume = (SystemClock.elapsedRealtime()-start)/1000;
            Bundle notice = new Bundle();
            notice.putString("stage", "resumed after " + resume + " seconds");
            sendStatus(7,notice);
            suspendViewer(a,Math.max(2000L,305000L-(SystemClock.elapsedRealtime()-start)));
            check("expiry with empty field", "!document.getElementById('authForm').hidden && document.getElementById('authToken').value==='' && !window.testPeer.signedIn");
            long expired = (SystemClock.elapsedRealtime()-start)/1000;
            return "PASS - real clock, resume at "+resume+"s, login required at "+expired+"s";
        } finally {
            runOnMainSync(a::finish);
        }
    }

    // Run on a dedicated secondary emulator monitor. No mirroring, screen
    // recording or changes to device permissions are used in this fixture.
    private void checkExternalDisplay() throws Exception {
        DisplayManager dm = getTargetContext().getSystemService(DisplayManager.class);
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && d.getName().startsWith("Emulator")
                    && d.getMode().getPhysicalWidth()==1920 && d.getMode().getPhysicalHeight()==1080) {
                second = d;
                break;
            }
        }
        if (second == null) throw new AssertionError("missing 1920x1080 external emulator monitor");
        exercise();
    }

    private void sendTestKey(int keyCode) {
        if (second == null) { sendKeyDownUpSync(keyCode); return; }
        runOnMainSync(() -> {
            web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,keyCode));
            web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,keyCode));
        });
    }
    // Explicitly requested on a disposable emulator. Stop before signing in,
    // registering a device, requesting projection or asking for accessibility.
    private String checkSetup() throws Exception {
        Activity a = startActivitySync(new Intent(getTargetContext(),ShareActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            if (!"off".equals(ShareEngine.phase())) return "already-running";
            runOnMainSync(() -> a.findViewById(R.id.shareStart).performClick());
            long until = SystemClock.uptimeMillis() + 45000;
            while (SystemClock.uptimeMillis() < until) {
                String phase = ShareEngine.phase();
                if ("login".equals(phase)) {
                    URI link = URI.create(ShareEngine.link());
                    if (!"https".equals(link.getScheme()) || !"login.tailscale.com".equals(link.getHost())) return "unexpected-login-domain";
                    if (ScreenShareService.running || ScreenShareService.controlling) return "unexpected-sharing";
                    return "login";
                }
                if ("error".equals(phase)) return "error";
                if ("https-required".equals(phase)) return "https-required";
                if ("ready".equals(phase)) return "already-registered";
                SystemClock.sleep(200);
            }
            return "setup-timeout";
        } finally {
            runOnMainSync(a::finish);
            waitForIdleSync();
            ShareEngine.work.submit(ShareEngine::stop).get(10, TimeUnit.SECONDS);
        }
    }
    private Activity openFixture() throws Exception {
        Intent start = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity = second == null ? startActivitySync(start) : startActivitySync(
            start.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
            ActivityOptions.makeBasic().setLaunchDisplayId(second.getDisplayId()).toBundle());
        if (second != null && activity.getWindow().getDecorView().getDisplay().getDisplayId() != second.getDisplayId())
            throw new AssertionError("incorrect display");
        String peer = read(getContext().getAssets().open("mobile-peer.js"))
            .replace("platform: 'macos'", "platform: '" + platform + "'")
            .replace("location.search.includes('login')", "true");
        if ("login".equals(preview)) peer = "Object.defineProperty(navigator,'languages',{value:['ko-KR']});" + peer;
        String displayLabel = switch (platform) {
            case "windows" -> "Windows PC";
            case "linux" -> "Linux PC";
            default -> "Mac Studio";
        };
        ViewerClient assets = new ViewerClient(activity.getAssets(), URI.create(ORIGIN), () -> {},
            DeviceLabels.role(activity), displayLabel, false);
        String html = assets.withRoute(read(activity.getAssets().open("web/index.html")))
            .replace("<head>", "<head><script>" + peer + "</script>");
        runOnMainSync(() -> {
            MainActivity launch = (MainActivity)activity;
            // Reserved .test origin with every request intercepted by this fixture.
            // Use a non-practice viewer to exercise the real Activity lifecycle.
            HostDiscovery.Computer device = new HostDiscovery.Computer(URI.create(ORIGIN),
                displayLabel,platform,SystemClock.elapsedRealtime());
            launch.renderHosts(true, java.util.Collections.singletonList(device));
            ViewGroup rows = launch.findViewById(R.id.devices);
            if (rows.getChildCount()!=1) throw new AssertionError("missing device");
            launch.renderHosts(true, java.util.Collections.emptyList());
            if (rows.getChildCount()!=0) throw new AssertionError("stale device");
            launch.renderHosts(true, java.util.Collections.singletonList(device));
            rows.getChildAt(0).performClick();
            web = find(activity.getWindow().getDecorView());
            web.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    if (request.isForMainFrame() && "mobile.test".equals(request.getUrl().getHost())) {
                        return new WebResourceResponse("text/html", "UTF-8",
                            new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
                    }
                    WebResourceResponse response = assets.shouldInterceptRequest(view, request);
                    if (response == null) return new WebResourceResponse("text/plain", "UTF-8", null);
                    return response;
                }
            });
            web.loadUrl(ORIGIN + "?login");
        });
        check("login", "document.querySelector('#authForm:not([hidden])') && document.activeElement.id==='authToken'");
        return activity;
    }
    private void exercise() throws Exception {
        Activity activity = openFixture();
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("local only", "testPeer.offers===0 && document.getElementById('remoteKeysButton').hidden && !document.querySelector('#remoteKeys[open]')");
        js("document.getElementById('loginSeconds').value='900';" +
            "document.getElementById('authToken').value='synthetic-only';" +
            "document.getElementById('authSubmit').click()");
        check("webrtc", "window.testPeer?.opened && document.querySelector('#connection').hidden && document.querySelector('#screen').currentTime>0");
        check("selected duration", "testPeer.seconds===900 && testPeer.logins===1");
        js("document.getElementById('stage').focus()");
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("prefix", "document.querySelector('#remoteKeys[open]')");
        sendTestKey(KeyEvent.KEYCODE_4);
        String selection = switch (platform) {
            case "windows" -> "5,8,MetaLeft|5,9,ShiftLeft|5,9,KeyS|6,9,KeyS|6,8,ShiftLeft|6,0,MetaLeft";
            case "linux" -> "5,1,ShiftLeft|5,1,PrintScreen|6,1,PrintScreen|6,0,ShiftLeft";
            default -> "5,8,MetaLeft|5,9,ShiftLeft|5,9,Digit4|6,9,Digit4|6,8,ShiftLeft|6,0,MetaLeft";
        };
        check("capture", "testPeer.keys.join('|')==='" + selection + "'");
        js("document.getElementById('remoteKeysButton').click();document.querySelector('[data-alias=\"5\"]').click()");
        String button = "macos".equals(platform)
            ? "5,8,MetaLeft|5,9,ShiftLeft|5,9,Digit5|6,9,Digit5|6,8,ShiftLeft|6,0,MetaLeft"
            : "5,4,AltLeft|5,4,PrintScreen|6,4,PrintScreen|6,0,AltLeft";
        String sequence = "testPeer.keys.join('|')==='" + selection + "|" + button + "'";
        check("button", sequence);
        int before = Integer.parseInt(js("innerWidth"));
        if (second != null) {
            check("external window", "innerWidth>=1500 && devicePixelRatio===1");
            String initial = js("innerWidth+'x'+innerHeight");
            Bundle notice = new Bundle();
            notice.putString("fixture","ready-to-resize");
            sendStatus(7,notice);
            check("external resize", "innerWidth>=1100 && innerWidth<=1400 && testPeer.offers===1");
            externalMetrics = "second monitor " + initial + " to " + js("innerWidth+'x'+innerHeight");
            js("document.getElementById('displayButton').click()");
            check("window dimensions", "document.querySelector('.alphaViewHeading .rowMeta').textContent.includes(innerWidth+' × '+innerHeight)");
            js("document.querySelector('[data-view=fill]').click();document.querySelector('.alphaViewDone').click()");
            check("video", "testPeer.offers===1 && document.querySelector('#screen').currentTime>1 && !document.querySelector('#screen').paused");
            runOnMainSync(activity::finish);
            waitForIdleSync();
            return;
        }
        runOnMainSync(() -> {
            ViewGroup.LayoutParams size = web.getLayoutParams();
            size.width = 2 * web.getWidth() / 3;
            web.setLayoutParams(size);
        });
        check("resize", "innerWidth < " + before + " && testPeer.offers===1 && !document.getElementById('screen').paused");
        runOnMainSync(() -> {
            ViewGroup.LayoutParams size = web.getLayoutParams();
            size.width = ViewGroup.LayoutParams.MATCH_PARENT;
            web.setLayoutParams(size);
        });
        check("restore", "innerWidth === " + before);
        js("document.getElementById('stage').focus()");
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("reopen", "document.querySelector('#remoteKeys[open]')");
        runOnMainSync(() -> activity.onWindowFocusChanged(false));
        check("blur", "!document.querySelector('#remoteKeys[open]') && " + sequence);
        check("continuity", "testPeer.offers===1 && document.getElementById('screen').currentTime>1");
        js("document.getElementById('displayButton').click()");
        check("local view first", "document.querySelector('.alphaLocalZoom') && !document.querySelector('.alphaHostModes').open");
        js("document.querySelector('[data-view=fill]').click();document.querySelector('.alphaViewDone').click()");
        check("view only", "testPeer.offers===1 && !document.querySelector('#panel').open");
        js("window.resumed=false;window.addEventListener('alpha-resumed',()=>{window.resumed=true})");
        suspendViewer(activity,1200);
        check("resume", "window.resumed && testPeer.logins===1 && testPeer.signedIn && document.querySelector('#connection').hidden");
        check("video after resume", "document.querySelector('#screen').currentTime>0 && !document.querySelector('#screen').paused");
        runOnMainSync(activity::finish);
        waitForIdleSync();
        SystemClock.sleep(1000);
        Activity reopened = openFixture();
        if (activity == reopened) throw new AssertionError("old activity reused");
        check("fresh login", "!testPeer.signedIn && testPeer.offers===0 && document.getElementById('authToken').value===''");
        runOnMainSync(reopened::finish);
    }
}
