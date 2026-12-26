package kr.local.alpharemote;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** A separate test APK drives the installed, non-debuggable local viewer. */
public final class MobileTest extends Instrumentation {
    private static final String ORIGIN = "https://mobile.test/";
    private boolean shareSetup;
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
            exercise();
            result.putString("mobile", "PASS - devices, login duration, video, F8+4, touch shortcut, resize, focus, background/resume, close and reopen");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("mobile", "FAIL - " + failure.getClass().getSimpleName() + " " + failure.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        }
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
        Activity activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        String peer = read(getContext().getAssets().open("mobile-peer.js"));
        ViewerClient assets = new ViewerClient(activity.getAssets(), URI.create(ORIGIN), () -> {});
        String html = read(activity.getAssets().open("web/index.html"))
            .replace("<head>", "<head><script>" + peer + "</script>");
        runOnMainSync(() -> {
            MainActivity launch = (MainActivity)activity;
            // Reserved .test origin with every request intercepted by this fixture.
            // Use a non-practice viewer to exercise the real Activity lifecycle.
            HostDiscovery.Computer device = new HostDiscovery.Computer(URI.create(ORIGIN),
                "Test desktop","linux",SystemClock.elapsedRealtime());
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
                    if (ORIGIN.equals(request.getUrl().toString()) || (ORIGIN + "?login").equals(request.getUrl().toString())) {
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
        sendKeyDownUpSync(KeyEvent.KEYCODE_F8);
        check("local only", "testPeer.offers===0 && document.getElementById('remoteKeysButton').hidden && !document.querySelector('#remoteKeys[open]')");
        js("document.getElementById('loginSeconds').value='900';" +
            "document.getElementById('authToken').value='synthetic-only';" +
            "document.getElementById('authSubmit').click()");
        check("webrtc", "window.testPeer?.opened && document.querySelector('#connection').hidden && document.querySelector('#screen').currentTime>0");
        check("selected duration", "testPeer.seconds===900 && testPeer.logins===1");
        js("document.getElementById('stage').focus()");
        sendKeyDownUpSync(KeyEvent.KEYCODE_F8);
        check("prefix", "document.querySelector('#remoteKeys[open]')");
        sendKeyDownUpSync(KeyEvent.KEYCODE_4);
        check("capture", "testPeer.keys.length===6 && testPeer.keys[2].join()==='5,9,Digit4' && testPeer.keys[5].join()==='6,0,MetaLeft'");
        js("document.getElementById('remoteKeysButton').click();document.querySelector('[data-alias=\"5\"]').click()");
        check("button", "testPeer.keys.length===12 && testPeer.keys[8].join()==='5,9,Digit5'");
        int before = Integer.parseInt(js("innerWidth"));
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
        sendKeyDownUpSync(KeyEvent.KEYCODE_F8);
        check("reopen", "document.querySelector('#remoteKeys[open]')");
        runOnMainSync(() -> activity.onWindowFocusChanged(false));
        check("blur", "!document.querySelector('#remoteKeys[open]') && testPeer.keys.length===12");
        check("continuity", "testPeer.offers===1 && document.getElementById('screen').currentTime>1");
        js("document.getElementById('displayButton').click()");
        check("local view first", "document.querySelector('.alphaLocalZoom') && !document.querySelector('.alphaHostModes').open");
        js("document.querySelector('[data-view=fill]').click();document.querySelector('.alphaViewDone').click()");
        check("view only", "testPeer.offers===1 && !document.querySelector('#panel').open");
        js("window.resumed=false;window.addEventListener('alpha-resumed',()=>{window.resumed=true})");
        ActivityMonitor monitor = addMonitor(ShareActivity.class.getName(), null, false);
        runOnMainSync(() -> activity.startActivity(new Intent(activity, ShareActivity.class)));
        Activity other = waitForMonitorWithTimeout(monitor, 7000);
        removeMonitor(monitor);
        if (other==null) throw new AssertionError("share screen not opened");
        SystemClock.sleep(1200);
        runOnMainSync(() -> {
            if (((MainActivity)activity).getLifecycle().getCurrentState() != androidx.lifecycle.Lifecycle.State.CREATED)
                throw new AssertionError("viewer did not stop");
            if (ScreenShareService.running || ScreenShareService.controlling)
                throw new AssertionError("sharing must be opt-in");
            other.finish();
        });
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
