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
import android.view.MotionEvent;
import static android.view.MotionEvent.ACTION_DOWN;
import static android.view.MotionEvent.ACTION_MOVE;
import static android.view.MotionEvent.ACTION_UP;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** A separate test APK drives the installed, non-debuggable local viewer. */
public final class MobileTest extends Instrumentation {
    private static final String ORIGIN = "https://mobile.test/";
    private boolean shareSetup;
    private boolean sharingWindow;
    private boolean shareForm;
    private boolean external;
    private boolean realTime;
    private boolean reloadDisplay;
    private boolean syntheticVideo;
    private boolean sandboxTransport;
    private String preview,idle,hostPassword;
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
    private static final long CALLBACK_MS = 3000, CONDITION_MS = 12000;
    private String callbackProbe = "";
    private int readTimeouts;
    private boolean delayedFirstRead;

    // A timeout must never replay a login, click or other action. Only the
    // read-only observations below can be sampled again, within one deadline.
    private String evaluate(String stage, String expression, long waitMs, boolean readOnly) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        WebView target = web;
        if (target == null || !target.post(() -> {
            if (result.isDone()) return;
            if (web != target || !target.isAttachedToWindow()) {
                result.completeExceptionally(new AssertionError("detached WebView at " + stage));
                return;
            }
            target.evaluateJavascript(expression, value -> {
                // Optional deterministic probes run only in the instrumented synthetic viewer.
                if (readOnly && "local only".equals(stage)) {
                    if ("lost-read".equals(callbackProbe)) return;
                    if ("late-read".equals(callbackProbe) && !delayedFirstRead) {
                        delayedFirstRead = true;
                        target.postDelayed(() -> result.complete(value), CALLBACK_MS + 350);
                        return;
                    }
                }
                if (!readOnly && "login submit".equals(stage) && "lost-action".equals(callbackProbe)) return;
                result.complete(value);
            });
        })) throw new AssertionError("WebView unavailable at " + stage);
        try {
            return result.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            result.cancel(false);
            if (!readOnly) throw new AssertionError("WebView action timeout at " + stage + " (not retried)");
            throw timeout;
        }
    }

    private void js(String stage, String expression) throws Exception {
        evaluate(stage, expression, CALLBACK_MS, false);
    }

    private String windowSize(String expression) throws Exception {
        return observeUntil("window size", expression, SystemClock.uptimeMillis() + CONDITION_MS, false);
    }

    private void check(String label, String condition) throws Exception {
        checkUntil(label, condition, SystemClock.uptimeMillis() + CONDITION_MS);
    }

    private void checkUntil(String label, String condition, long until) throws Exception {
        // Report only fixture state, never the URL, form values or JS errors.
        observeUntil(label, "(()=>{try{if(Boolean(" + condition + "))return true}catch{}" +
            "return [location.pathname==='/display/main',!!window.testPeer," +
            "!!window.testPeer?.signedIn,!!document.querySelector('#authForm:not([hidden])')].map(Number).join('')})()", until, true);
    }

    private String observeUntil(String label, String expression, long until, boolean condition) throws Exception {
        int polls = 0, lost = 0;
        String state = "";
        while (true) {
            long remaining = until - SystemClock.uptimeMillis();
            if (remaining <= 0) break;
            polls++;
            try {
                String value = evaluate(label, expression, Math.min(remaining, CALLBACK_MS), true);
                if (condition ? "true".equals(value) : value != null && !"null".equals(value)) return value;
                if (condition && value != null && value.matches("\"[01]{4}\""))
                    state = " state(display,peer,signedIn,form)=" + value.substring(1,5);
            } catch (TimeoutException timeout) {
                lost++;
                readTimeouts++;
            }
            long sleep = Math.min(100, until - SystemClock.uptimeMillis());
            if (sleep > 0) SystemClock.sleep(sleep);
        }
        throw new AssertionError("WebView condition timeout at " + label + " polls=" + polls + " lost=" + lost + state);
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        sharingWindow = args != null && "yes".equals(args.getString("sharingWindow"));
        if (args!=null) {idle=args.getString("idleTest");hostPassword=args.getString("hostPasswordTest");}
        shareSetup = args != null && "yes".equals(args.getString("checkShareSetup"));
        shareForm = args != null && "yes".equals(args.getString("checkShareForm"));
        external = args != null && "yes".equals(args.getString("secondaryDisplay"));
        realTime = args != null && "yes".equals(args.getString("fiveMinutes"));
        reloadDisplay = args != null && "yes".equals(args.getString("reloadDisplay"));
        syntheticVideo = args != null && "yes".equals(args.getString("syntheticVideo"));
        sandboxTransport = args != null && "yes".equals(args.getString("sandboxTransport"));
        if (args != null) {
            preview = args.getString("routePreview");
            callbackProbe = args.getString("callbackProbe", "");
            String choice = args.getString("targetPlatform", "macos");
            if ("windows".equals(choice) || "linux".equals(choice) || "android".equals(choice)) platform = choice;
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
            if (!callbackProbe.isEmpty() && !callbackProbe.matches("normal|late-read|lost-read|lost-action"))
                throw new IllegalArgumentException("unknown callback probe");
            if (realTime && reloadDisplay)
                throw new IllegalArgumentException("run fiveMinutes and reloadDisplay separately");
            if (hostPassword!=null) {
                result.putString("mobile",HostPasswordFixture.run(this,hostPassword));
            } else if (idle!=null) {
                result.putString("mobile",IdleVideoFixture.run(this,idle));
            } else if (sharingWindow) {
                SharingWindowFixture.run(this);
                result.putString("mobile", "PASS - sharing window lowered without forwarding the first tap");
            } else if (shareForm) {
                checkShareForm();
                result.putString("mobile", "PASS - one-use touch, notification denial and projection cancellation, no sharing requested");
            } else if (preview != null) {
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
            } else if (realTime || reloadDisplay) {
                result.putString("mobile", checkRealTime());
            } else if ("android".equals(platform)) {
                exerciseAndroidGestures();
                result.putString("mobile", "PASS - Android touch, magnifier, live drag, blocked notice, home, 12 taps, precise click, direct and precise holds");
            } else if (external) {
                checkExternalDisplay();
                result.putString("mobile", "PASS - " + platform + " " + externalMetrics + " F8+4, touch shortcut and same video session");
            } else {
                exercise();
                if ("late-read".equals(callbackProbe) && (!delayedFirstRead || readTimeouts < 1))
                    throw new AssertionError("late-read probe did not run");
                if ("lost-action".equals(callbackProbe) || "lost-read".equals(callbackProbe))
                    throw new AssertionError("fault probe unexpectedly succeeded");
                result.putInt("readTimeouts", readTimeouts);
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
            if ("inventory".equals(preview)) {
                byte[] data=ShareEngine.directory(getTargetContext().getCacheDir()+"/no-device-list-fixture",
                    "100.64.0.10",false);
                if (!"link".equals(new org.json.JSONObject(new String(data,StandardCharsets.UTF_8)).getString("state"))
                        || !"off".equals(ShareEngine.phase()))
                    throw new AssertionError("implicit registration or sharing");
                URI origin=URI.create("https://pc.demo.ts.net:7443/");
                var raw=new org.json.JSONObject().put("service","alpharemote").put("platform","windows")
                        .put("name","Desk").put("ready",false).put("reason","password");
                if(!"password".equals(HostDiscovery.device(origin,"fake","Desk",raw).issue()))
                    throw new AssertionError("reason not decoded");
                raw.put("ready",true).put("platform","android");
                if(!HostDiscovery.device(origin,"fake","Desk",raw).viewOnly())
                    throw new AssertionError("mobile mode must be explicit");
                raw.put("viewOnly",false);
                if(HostDiscovery.device(origin,"fake","Desk",raw).viewOnly())
                    throw new AssertionError("verified control disabled");
                raw.put("standby",true).put("ready",false).put("reason","locked");
                var paused=HostDiscovery.device(origin,"fake","Desk",raw);
                if(!paused.standby() || paused.connectable() || !"locked".equals(paused.issue()))
                    throw new AssertionError("locked standby allowed a connection");
                runOnMainSync(() -> inventoryPreview(launch,tablet,target));
                waitForIdleSync();
                SystemClock.sleep(400);
                runOnMainSync(() -> {
                    if(((ViewGroup)launch.findViewById(R.id.devices)).getChildCount()!=6)
                        throw new AssertionError("late callback erased directory");
                });
            }
            if ("groups".equals(preview) || "groups-ui".equals(preview)) {
                runOnMainSync(() -> groupsPreview(launch,tablet,target,labels));
                waitForIdleSync();
            }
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
            SystemClock.sleep("groups-ui".equals(preview) ? 45000 : 6500);
        } finally {
            if (activity!=null) runOnMainSync(activity::finish);
            var restore=labels.edit().putString("local_display_name", original);
            if ("groups".equals(preview)||"groups-ui".equals(preview)) {
                for (String id:new String[]{"studio","mini","msi","phone","office","droidpod","minis-android","nvsync-office","alpha-android-1"})
                    restore.remove("group:fixture-"+id).remove("star:fixture-"+id);
            }
            restore.commit();
        }
    }

    private HostDiscovery.Computer sample(String id,String name,String os,String issue) {
        return new HostDiscovery.Computer(URI.create("https://"+id+".demo.ts.net:7443/"),name,os,1L,
            "android".equals(os)?"phone":"desktop",false,issue,"fixture-"+id);
    }

    private void groupsPreview(MainActivity launch,boolean tablet,String target,android.content.SharedPreferences labels) {
        var phone=sample("phone",target,"android","unreachable");
        var share=new HostDiscovery.Computer(URI.create("https://alpha-android-1.demo.ts.net:7443/"),target,"android",2L,
            tablet?"phone":"tablet",false,"","fixture-alpha-android-1",phone.id());
        var all=java.util.Arrays.asList(sample("studio","Mac Studio","macos",""),sample("mini","Mac mini","macos",""),
            sample("msi","MSI","linux",""),sample("office","작업실 PC","windows","unreachable"),phone,share,
            sample("droidpod","DroidPod","android","unreachable"),sample("minis-android","minis-android","android","offline"),
            sample("nvsync-office","nvsync-office","macos","offline"));
        String me=tablet?"galaxy-tab":"galaxy-phone";
        ViewGroup list=launch.findViewById(R.id.devices);
        labels.edit().remove("group:"+phone.id()).apply();
        launch.renderInventory(true,all,"linked",me);
        if (list.getChildCount()!=6 || !((android.widget.TextView)launch.findViewById(R.id.discoveryState)).getText().toString().contains("5대"))
            throw new AssertionError("physical and secondary registration count");
        View phoneRow=list.getChildAt(3);
        if (!phoneRow.isClickable() || !((android.widget.TextView)phoneRow.findViewById(R.id.deviceHint)).getText().toString().contains("통합"))
            throw new AssertionError("lost verified mobile target");
        list.getChildAt(5).performClick();
        if (list.getChildCount()!=9) throw new AssertionError("expand apps");
        launch.renderInventory(true,all,"linked",me);
        if (list.getChildCount()!=9) throw new AssertionError("disclosure lost on heartbeat");
        list.getChildAt(5).performClick();
        if (list.getChildCount()!=6) throw new AssertionError("collapse apps");
        labels.edit().putString("group:"+phone.id(),"HIDDEN").apply();
        launch.renderInventory(true,all,"linked",me);
        if (phoneRow.isAttachedToWindow() || list.getChildCount()!=6) throw new AssertionError("hidden target still accessible");
        list.getChildAt(5).performClick();
        if(list.getChildCount()!=7 || list.getChildAt(6).isClickable())throw new AssertionError("hidden row opened viewer");
        list.getChildAt(6).findViewById(R.id.deviceAction).performClick();
        if(list.getChildCount()!=6 || DeviceLabels.place(launch,phone.id())!=DeviceGroups.Place.AUTO)
            throw new AssertionError("restore lost");
        View info=list.getChildAt(4).findViewById(R.id.deviceAction);
        if(!info.isClickable() || !"연결 안내".contentEquals(((android.widget.TextView)info).getText()))
            throw new AssertionError("setup action missing");
    }

    private void inventoryPreview(MainActivity launch, boolean tablet, String target) {
        var mac=new HostDiscovery.Computer(URI.create("https://studio.demo.ts.net:7443/"),"Mac Studio","macos",1L,"desktop",false);
        var phone=new HostDiscovery.Computer(URI.create("https://galaxy.demo.ts.net:7443/"),target,"android",2L,tablet?"phone":"tablet",false);
        var ipad=new HostDiscovery.Computer(URI.create("https://ipad.demo.ts.net:7443/"),"iPad Air","ios",3L,"tablet",true);
        var windows=new HostDiscovery.Computer(URI.create("https://office.demo.ts.net:7443/"),"작업실 PC","windows",4L,"desktop",false,"unreachable","w");
        var linux=new HostDiscovery.Computer(URI.create("https://linux.demo.ts.net:7443/"),"Linux 노트북","linux",4L,"laptop",false,"offline","l");
        var display=new HostDiscovery.Computer(null,"서재의 컴퓨터","macos",4L,"desktop",false,"no-address","n");
        var all=java.util.Arrays.asList(mac,phone,ipad,windows,linux,display);
        String me=tablet?"galaxy-tab":"galaxy-phone";
        launch.renderInventory(true,all,"linked",me);
        ViewGroup list=launch.findViewById(R.id.devices);
        if(list.getChildCount()!=6)throw new AssertionError("unseen devices dropped");
        View oldMac=list.getChildAt(0);
        String guide=((android.widget.TextView)launch.findViewById(R.id.guide)).getText().toString();
        if(!guide.contains("제어 가능 2")||!guide.contains("보기 전용 1")||!guide.contains("연결 불가 3"))
            throw new AssertionError("misleading counts");
        if(!oldMac.isClickable()||!list.getChildAt(2).isClickable())throw new AssertionError("ready action missing");
        for(int i=3;i<6;i++) {
            View blocked=list.getChildAt(i);
            if(blocked.isClickable()||blocked.performClick())throw new AssertionError("unavailable row opened");
            var detail=(android.widget.TextView)blocked.findViewById(R.id.deviceReason);
            if(detail.getVisibility()!=View.VISIBLE||detail.length()==0)throw new AssertionError("missing reason");
        }
        launch.renderInventory(true,all,"linked",me);
        if(oldMac!=list.getChildAt(0))throw new AssertionError("heartbeat changed rows");
        var stopped=new HostDiscovery.Computer(mac.address(),mac.name(),mac.platform(),10L,mac.deviceType(),false,"screen",mac.id());
        launch.renderInventory(true,java.util.Arrays.asList(stopped,linux),"linked",me);
        if(list.getChildCount()!=2 || list.getChildAt(0).isClickable())throw new AssertionError("stale control");
        if(!((android.widget.TextView)list.getChildAt(0).findViewById(R.id.deviceReason)).getText().toString().contains("화면 기록"))
            throw new AssertionError("reason update");
        launch.renderInventory(true,java.util.Collections.emptyList(),"link","");
        if(launch.findViewById(R.id.linkDirectory).getVisibility()!=View.VISIBLE||list.getChildCount()!=0)
            throw new AssertionError("directory not linked");
        launch.renderInventory(true,all,"linked",me);
        if(launch.findViewById(R.id.linkDirectory).getVisibility()==View.VISIBLE)throw new AssertionError("duplicate sign-in");
    }

    // Exercise the actual UI state without granting accessibility or invoking
    // Android's capture dialog, and without preparing a network node.
    private void checkShareForm() {
        ShareActivity share = (ShareActivity)startActivitySync(new Intent(getTargetContext(), ShareActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            runOnMainSync(() -> {
                android.widget.CheckBox box = share.findViewById(R.id.touchConsent);
                if (box.isChecked() || box.isSaveEnabled() || share.consumeTouchChoice())
                    throw new AssertionError("touch must be opt-in");
                box.setChecked(true);
                if (!share.consumeTouchChoice() || box.isChecked() || share.consumeTouchChoice())
                    throw new AssertionError("touch choice was reused");
                box.setChecked(true);
                share.notificationResult(false);
                if (box.isChecked()) throw new AssertionError("touch retained after notification denial");
                android.widget.EditText field = share.findViewById(R.id.sharePass);
                for (int code : new int[]{Activity.RESULT_CANCELED, Activity.RESULT_OK}) {
                    box.setChecked(true);
                    field.setText("synthetic-only");
                    // No projection data, even on a nominally successful response.
                    share.projectionResult(new androidx.activity.result.ActivityResult(code, null));
                    if (box.isChecked() || field.length()!=0)
                        throw new AssertionError("share form retained after cancellation");
                }
                if (ScreenShareService.hasPending() || ScreenShareService.running ||
                        ScreenShareService.controlling || !"off".equals(ShareEngine.phase()))
                    throw new AssertionError("unexpected sharing");
            });
        } finally {
            runOnMainSync(share::finish);
            waitForIdleSync();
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
            js("login submit", "document.getElementById('loginSeconds').value='300';" +
               "document.getElementById('authToken').value='synthetic-only';" +
               "document.getElementById('authSubmit').click()");
            check("real clock session", "testPeer.opened && testPeer.seconds===300 && testPeer.logins===1 && document.getElementById('screen').currentTime>0");
            if (reloadDisplay) {
                check("display route", "location.pathname==='/display/main' && testPeer.signedIn");
                runOnMainSync(web::reload);
                check("display reload", "location.pathname==='/display/main' && window.testPeer && !testPeer.signedIn" +
                    " && testPeer.offers===0 && !document.getElementById('authForm').hidden && document.getElementById('authToken').value===''");
                return "PASS - display reload, new fixture, empty login form";
            }
            long start = SystemClock.elapsedRealtime();
            js("resume listener", "window.resumed=false;window.addEventListener('alpha-resumed',()=>{window.resumed=true})");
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
        String mock = read(getContext().getAssets().open("mobile-peer.js"))
            .replace("platform: 'macos'", "platform: '" + platform + "'")
            .replace("location.search.includes('login')", "true");
        String peer = "login".equals(preview)
            ? "Object.defineProperty(navigator,'languages',{value:['ko-KR']});" + mock : mock;
        String displayLabel = switch (platform) {
            case "windows" -> "Windows PC";
            case "linux" -> "Linux PC";
            case "android" -> "Test tablet";
            default -> "Mac Studio";
        };
        CompletableFuture<Void> page = new CompletableFuture<>();
        AtomicInteger documents = new AtomicInteger();
        long deadline = SystemClock.uptimeMillis() + CONDITION_MS;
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
            // MainActivity attaches its configured WebView before the first
            // loadUrl. Intercept that single navigation, including the actual
            // route label, instead of racing it with another document load.
            ViewGroup root = (ViewGroup)((View)launch.findViewById(R.id.form).getParent()).getParent();
            web = null;
            root.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override public void onChildViewRemoved(View parent, View child) {}
                @Override public void onChildViewAdded(View parent, View child) {
                    if (!(child instanceof WebView target)) return;
                    WebViewClient assets = target.getWebViewClient();
                    if (!(assets instanceof ViewerClient)) throw new AssertionError("missing viewer client");
                    web = target;
                    target.setWebViewClient(new WebViewClient() {
                        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                            WebResourceResponse response = assets.shouldInterceptRequest(view, request);
                            // The viewer replaces / with /display/main. On expiry it reloads
                            // that document. Keep the mock on HTML approved by ViewerClient.
                            if (request.isForMainFrame() && request.getUrl().toString().startsWith(ORIGIN)) {
                                try {
                                    if (response == null || response.getStatusCode()!=200 ||
                                            !"text/html".equals(response.getMimeType()))
                                        throw new IOException("missing viewer HTML");
                                    String html = read(response.getData())
                                        .replace("<head>", "<head><script>" + peer + "</script>");
                                    response.setData(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
                                    documents.incrementAndGet();
                                } catch (Exception problem) {
                                    page.completeExceptionally(problem);
                                    return new WebResourceResponse("text/plain","UTF-8",null);
                                }
                            }
                            // Never fall through to network requests for the test host.
                            return response != null ? response : new WebResourceResponse("text/plain","UTF-8",null);
                        }
                        @Override public void onPageFinished(WebView view, String url) {
                            if (view == target && ORIGIN.equals(url)) page.complete(null);
                        }
                    });
                }
            });
            try {
                if (!rows.getChildAt(0).performClick() || web == null) throw new AssertionError("viewer not attached");
            } finally {
                root.setOnHierarchyChangeListener(null);
            }
        });
        try {
            page.get(Math.max(1, deadline-SystemClock.uptimeMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            throw new AssertionError("initial page timeout, documents=" + documents.get());
        }
        checkUntil("login", "document.querySelector('#authForm:not([hidden])') && document.activeElement.id==='authToken'", deadline);
        if (documents.get()!=1) throw new AssertionError("unexpected document count " + documents.get());
        return activity;
    }
    // Inject into our own synthetic WebView only. The first down must reach
    // the return channel while the contact is still stationary.
    private void gesture(long down,int action,float x,float y) {
        runOnMainSync(()->{
            var e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x*web.getWidth(),y*web.getHeight(),0);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            web.dispatchTouchEvent(e);
            e.recycle();
        });
        SystemClock.sleep(38);
    }
    private void button(String id) throws Exception {
        // Wait until the button can actually receive the synthetic touch.
        // Never click twice if the first input takes time to arrive.
        String center = "(()=>{const el=document.getElementById('"+id+"');const r=el.getBoundingClientRect();"+
            "const x=r.left+r.width/2,y=r.top+r.height/2;"+
            "return el.contains(document.elementFromPoint(x,y))?[x/innerWidth,y/innerHeight]:null})()";
        var coord=new org.json.JSONArray(windowSize(center));
        float x=(float)coord.getDouble(0),y=(float)coord.getDouble(1);
        if (x<=0||y<=0||x>=1||y>=1) throw new AssertionError("offscreen "+id);
        long t=SystemClock.uptimeMillis();
        gesture(t,ACTION_DOWN,x,y);gesture(t,ACTION_UP,x,y);
    }
    private void exerciseAndroidGestures() throws Exception {
        if(!"ranchu".equals(android.os.Build.HARDWARE))throw new AssertionError("emulator only");
        Activity a=openFixture();
        try {
            js("fixture login","document.getElementById('loginSeconds').value='900';document.getElementById('authToken').value='synthetic-only';document.getElementById('authSubmit').click()");
            check("video","testPeer.opened && document.querySelector('#connection').hidden && document.querySelector('#screen').currentTime>0.3");
            js("select direct mode","const mouse=document.getElementById('mouseButton');if(mouse.getAttribute('aria-pressed')==='true')mouse.click()");
            check("direct mode","document.getElementById('mouseButton').getAttribute('aria-pressed')==='false'");
            check("precision available","document.querySelector('#aimToggle').clientWidth>25");
            button("aimToggle");
            check("aim instruction","!document.querySelector('#aimHint').hidden");
            long t=SystemClock.uptimeMillis();
            gesture(t,ACTION_DOWN,.34f,.4f);gesture(t,ACTION_MOVE,.36f,.43f);gesture(t,ACTION_UP,.36f,.43f);
            check("no injection on aim","!document.querySelector('#aimClick').hidden && document.querySelector('#aimLens').clientWidth>30 && testPeer.pointer.length===0");
            t=SystemClock.uptimeMillis();
            gesture(t,ACTION_DOWN,.5f,.55f);
            checkUntil("precision hold before movement","testPeer.pointer.join(',')==='2'",t+1600);
            for(int i=1;i<=12;i++) gesture(t,ACTION_MOVE,.5f+i*.009f,.55f+i*.01f);
            check("in flight before release","testPeer.pointer[0]===2 && testPeer.pointer.filter(k=>k===1).length>=3 && !testPeer.pointer.includes(3)");
            gesture(t,ACTION_UP,.608f,.67f);
            check("release","testPeer.pointer.at(-1)===3 && document.querySelector('#aimLens').hidden");
            js("show notice","testPeer.channel.send('alpha-touch-blocked')");
            check("blocked notice","document.querySelector('#touchNotice').clientHeight>10");
            button("touchHome");
            check("home","testPeer.keys.some(k=>k[2]==='Home') && document.querySelector('#touchNotice').hidden");
            js("reset test count","testPeer.pointer.length=0");
            for(int i=0;i<12;i++){t=SystemClock.uptimeMillis();gesture(t,ACTION_DOWN,.4f,.38f);gesture(t,ACTION_UP,.4f,.38f);}
            check("12 clean taps","testPeer.pointer.join(',')==='2,3,'.repeat(12).slice(0,-1)");
            button("aimToggle");
            check("next aim","!document.querySelector('#aimHint').hidden");
            t=SystemClock.uptimeMillis();
            gesture(t,ACTION_DOWN,.3f,.42f);gesture(t,ACTION_UP,.3f,.42f);
            check("tap available","!document.querySelector('#aimClick').hidden");
            button("aimClick");
            check("single tap","testPeer.pointer.length===26 && testPeer.pointer.at(-1)===3 && document.querySelector('#aimLens').hidden");
            js("reset test count","testPeer.pointer.length=0");
            t=SystemClock.uptimeMillis();
            gesture(t,ACTION_DOWN,.34f,.4f);
            checkUntil("direct hold before movement","testPeer.pointer.join(',')==='2'",t+1600);
            js("contact acknowledgement","testPeer.channel.send('alpha-touch-held')");
            check("hold receipt","document.getElementById('pressNotice').clientHeight>8");
            gesture(t,ACTION_MOVE,.45f,.45f);
            check("held drag","testPeer.pointer.join(',')==='2,1'");
            gesture(t,ACTION_UP,.45f,.45f);
            check("one release","testPeer.pointer.join(',')==='2,1,3' && document.getElementById('pressNotice').hidden");
            js("clear popup counts","testPeer.pointer.length=0");
            for(int i=0;i<2;i++){
                button("popupToggle");
                check("popup choices","document.getElementById('popupMove').clientWidth>5");
                if(i==1)button("popupSize");
                check("selected action","document.getElementById('"+(i==0?"popupMove":"popupSize")+"').getAttribute('aria-pressed')==='true'");
                t=SystemClock.uptimeMillis();
                gesture(t,ACTION_DOWN,.41f,.45f);gesture(t,ACTION_MOVE,.53f,.54f);
                check("local preview","document.getElementById('popupArrow').clientWidth>1");
                gesture(t,ACTION_UP,.53f,.54f);
                check("remote completion","testPeer.popup.length==="+(i*2+2)+" && !document.getElementById('pressNotice').hidden && !document.body.classList.contains('moving-popup')");
            }
            check("popup wire","testPeer.popup.join(',')==='window-begin,window-move,window-begin,window-resize' && testPeer.pointer.length===0");
        } finally { runOnMainSync(a::finish); }
    }
    private void exercise() throws Exception {
        Activity activity = openFixture();
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("local only", "testPeer.offers===0 && document.getElementById('remoteKeysButton').hidden && !document.querySelector('#remoteKeys[open]')");
        js("login submit", "document.getElementById('loginSeconds').value='900';" +
            "document.getElementById('authToken').value='synthetic-only';" +
            "document.getElementById('authSubmit').click()");
        check("webrtc", "window.testPeer?.opened && document.querySelector('#connection').hidden && document.querySelector('#screen').currentTime>0");
        check("selected duration", "testPeer.seconds===900 && testPeer.logins===1");
        js("stage focus", "document.getElementById('stage').focus()");
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("prefix", "document.querySelector('#remoteKeys[open]')");
        sendTestKey(KeyEvent.KEYCODE_4);
        String selection = switch (platform) {
            case "windows" -> "5,8,MetaLeft|5,9,ShiftLeft|5,9,KeyS|6,9,KeyS|6,8,ShiftLeft|6,0,MetaLeft";
            case "linux" -> "5,1,ShiftLeft|5,1,PrintScreen|6,1,PrintScreen|6,0,ShiftLeft";
            default -> "5,8,MetaLeft|5,9,ShiftLeft|5,9,Digit4|6,9,Digit4|6,8,ShiftLeft|6,0,MetaLeft";
        };
        check("capture", "testPeer.keys.join('|')==='" + selection + "'");
        js("shortcut click", "document.getElementById('remoteKeysButton').click();document.querySelector('[data-alias=\"5\"]').click()");
        String button = "macos".equals(platform)
            ? "5,8,MetaLeft|5,9,ShiftLeft|5,9,Digit5|6,9,Digit5|6,8,ShiftLeft|6,0,MetaLeft"
            : "5,4,AltLeft|5,4,PrintScreen|6,4,PrintScreen|6,0,AltLeft";
        String sequence = "testPeer.keys.join('|')==='" + selection + "|" + button + "'";
        check("button", sequence);
        int before = Integer.parseInt(windowSize("innerWidth"));
        if (second != null) {
            check("external window", "innerWidth>=1500 && devicePixelRatio===1");
            String initial = windowSize("innerWidth+'x'+innerHeight");
            Bundle notice = new Bundle();
            notice.putString("fixture","ready-to-resize");
            sendStatus(7,notice);
            check("external resize", "innerWidth>=1100 && innerWidth<=1400 && testPeer.offers===1");
            externalMetrics = "second monitor " + initial + " to " + windowSize("innerWidth+'x'+innerHeight");
            js("open display", "document.getElementById('displayButton').click()");
            check("window dimensions", "document.querySelector('.alphaViewHeading .rowMeta').textContent.includes(innerWidth+' × '+innerHeight)");
            js("apply fill", "document.querySelector('[data-view=fill]').click();document.querySelector('.alphaViewDone').click()");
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
        js("stage focus", "document.getElementById('stage').focus()");
        sendTestKey(KeyEvent.KEYCODE_F8);
        check("reopen", "document.querySelector('#remoteKeys[open]')");
        runOnMainSync(() -> activity.onWindowFocusChanged(false));
        check("blur", "!document.querySelector('#remoteKeys[open]') && " + sequence);
        check("continuity", "testPeer.offers===1 && document.getElementById('screen').currentTime>1");
        js("open display", "document.getElementById('displayButton').click()");
        check("local view first", "document.querySelector('.alphaLocalZoom') && !document.querySelector('.alphaHostModes').open");
        js("apply fill", "document.querySelector('[data-view=fill]').click();document.querySelector('.alphaViewDone').click()");
        check("view only", "testPeer.offers===1 && !document.querySelector('#panel').open");
        js("resume listener", "window.resumed=false;window.addEventListener('alpha-resumed',()=>{window.resumed=true})");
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
