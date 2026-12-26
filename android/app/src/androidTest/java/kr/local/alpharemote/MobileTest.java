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
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("mobile", "PASS - device list, login, video, F8 then 4, on-screen capture, resize, blur, same session");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("mobile", "FAIL - " + failure.getClass().getSimpleName() + " " + failure.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void exercise() throws Exception {
        Activity activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        String peer = read(getContext().getAssets().open("mobile-peer.js"));
        ViewerClient assets = new ViewerClient(activity.getAssets(), URI.create(ORIGIN), () -> {});
        String html = read(activity.getAssets().open("web/index.html"))
            .replace("<head>", "<head><script>" + peer + "</script>");
        runOnMainSync(() -> {
            MainActivity launch = (MainActivity)activity;
            // This row points only at the in-app practice origin, never at a real machine.
            HostDiscovery.Computer device = new HostDiscovery.Computer(ViewerClient.PRACTICE,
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
        sendKeyDownUpSync(KeyEvent.KEYCODE_F8);
        check("local only", "testPeer.offers===0 && document.getElementById('remoteKeysButton').hidden && !document.querySelector('#remoteKeys[open]')");
        runOnMainSync(() -> web.loadUrl(ORIGIN));
        check("webrtc", "window.testPeer?.opened && document.querySelector('#connection').hidden && document.querySelector('#screen').currentTime>0");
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
        runOnMainSync(activity::finish);
    }
}
