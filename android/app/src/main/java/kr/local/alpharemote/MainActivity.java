package kr.local.alpharemote;

import android.annotation.SuppressLint;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.Button;
import java.util.List;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;

public final class MainActivity extends ComponentActivity {
    private final ActivityResultLauncher<String> sourcePicker = registerForActivityResult(
        new ActivityResultContracts.CreateDocument("application/zip"), this::writeSource);
    private final ViewerFiles files = new ViewerFiles(this);
    private FrameLayout root;
    private View home;
    private WebView viewer;
    private boolean practicing;
    private View fullScreen;
    private WebChromeClient.CustomViewCallback leaveFull;
    private SharedPreferences prefs;
    private HostDiscovery discovery;
    private boolean started;
    private boolean manual;
    private int homeDensity;
    private float homeFontScale;
    private DeviceList deviceList;
    private String destination = "";
    private boolean showingShare;
    private final Runnable shareCheck = new Runnable() {
        @Override public void run() {
            if (!started || viewer != null) return;
            if (showingShare != (ScreenShareService.running || StandbyService.requested(MainActivity.this))) {
                renderIdentity();
                refreshDiscovery();
            } else if (showingShare) {
                if(StandbyService.requested(MainActivity.this))renderStandby();
                root.postDelayed(this,800);
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        root = new FrameLayout(this);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() |
                    WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { goBack(); }
        });
        prefs = getSharedPreferences("viewer", MODE_PRIVATE);
        showForm();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (config.densityDpi != homeDensity || config.fontScale != homeFontScale) showForm();
        root.requestApplyInsets();
    }

    private void showForm() {
        // Reinflate dp/sp values when moving to a monitor, without replacing the WebView.
        Configuration config = getResources().getConfiguration();
        homeDensity = config.densityDpi;
        homeFontScale = config.fontScale;
        String text = prefs.getString("address", "");
        boolean checked = prefs.contains("address");
        if (home != null) {
            text = ((EditText)home.findViewById(R.id.address)).getText().toString();
            checked = ((CheckBox)home.findViewById(R.id.remember)).isChecked();
            deviceList.reset();
            root.removeView(home);
        }
        home = getLayoutInflater().inflate(R.layout.home, root, false);
        home.setVisibility(viewer == null ? View.VISIBLE : View.GONE);
        root.addView(home, 0);
        deviceList = new DeviceList(home,this::open,this::refreshDiscovery);
        // Keep the address form readable when a DeX window moves between displays.
        home.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float scale = getResources().getDisplayMetrics().density;
            boolean wide = r - l >= 840 * scale && getResources().getConfiguration().fontScale <= 1.35f;
            int gutter = Math.max(Math.round((wide ? 26 : 16) * scale),
                (r - l - Math.round((wide ? 960 : 500) * scale)) / 2);
            LinearLayout form = v.findViewById(R.id.form);
            if (form.getPaddingLeft() != gutter) {
                form.setPadding(gutter, form.getPaddingTop(), gutter, form.getPaddingBottom());
            }
            LinearLayout columns=v.findViewById(R.id.deviceColumns);
            int orientation=wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
            if (columns.getOrientation() == orientation) return;
            columns.setOrientation(orientation);
            LinearLayout left=v.findViewById(R.id.controlPane);
            LinearLayout right=v.findViewById(R.id.targetsPane);
            View tools=v.findViewById(R.id.toolsPane);
            ((LinearLayout)tools.getParent()).removeView(tools);
            (wide ? left : form).addView(tools);
            left.setLayoutParams(new LinearLayout.LayoutParams(wide ? 0 : -1,-2,wide ? 0.39f : 0));
            LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(wide ? 0 : -1,-2,wide ? 0.61f : 0);
            if (wide) row.setMarginStart(Math.round(32 * scale));
            right.setLayoutParams(row);
        });
        EditText address = findViewById(R.id.address);
        CheckBox remember = findViewById(R.id.remember);
        address.setText(text);
        remember.setChecked(checked);
        remember.setOnCheckedChangeListener((button, isChecked) -> {
            if (!isChecked) prefs.edit().remove("address").apply();
        });
        View connect = findViewById(R.id.connect);
        connect.setOnClickListener(v -> {
            URI origin = HostAddress.parse(address.getText().toString());
            TextView error = home.findViewById(R.id.error);
            if (origin == null) {
                error.setText(R.string.bad_address);
                error.setVisibility(View.VISIBLE);
                address.requestFocus();
                return;
            }
            error.setVisibility(View.GONE);
            if (remember.isChecked()) prefs.edit().putString("address", origin.toString()).apply();
            open(origin);
        });
        address.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            connect.performClick();
            return true;
        });
        View fields = home.findViewById(R.id.manualFields);
        fields.setVisibility(manual ? View.VISIBLE : View.GONE);
        home.findViewById(R.id.manual).setOnClickListener(v -> {
            manual = !manual;
            fields.setVisibility(manual ? View.VISIBLE : View.GONE);
            if (manual) address.requestFocus();
        });
        home.findViewById(R.id.refresh).setOnClickListener(v -> refreshDiscovery());
        home.findViewById(R.id.linkDirectory).setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.link_devices).setMessage(R.string.link_details)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.sign_in,(dialog,which) -> {
                HostDiscovery target = discovery;
                if (target==null) return;
                v.setEnabled(false);
                target.authorize(value -> {
                    v.setEnabled(true);
                    if (!started || target != discovery || isFinishing()) return;
                    Uri link = Uri.parse(value);
                    if ("https".equals(link.getScheme()) && "login.tailscale.com".equals(link.getAuthority())) {
                        try { startActivity(new Intent(Intent.ACTION_VIEW,link)); }
                        catch (android.content.ActivityNotFoundException e) {
                            Toast.makeText(this,R.string.directory_error,Toast.LENGTH_SHORT).show();
                        }
                    } else refreshDiscovery();
                });
            }).show());
        home.findViewById(R.id.editLocal).setOnClickListener(v -> DeviceLabels.rename(this,null,() -> {
            renderIdentity();
            refreshDiscovery();
        }));
        home.findViewById(R.id.stopSharing).setOnClickListener(v -> {
            if(StandbyService.requested(this)){
                StandbyService.stop(this);
                renderIdentity();refreshDiscovery();return;
            }
            if (!ScreenShareService.running) return;
            v.setEnabled(false);
            ((TextView)home.findViewById(R.id.sharingInfo)).setText(R.string.stopping);
            stopService(new Intent(this,ScreenShareService.class));
        });
        renderIdentity();
        if (started && viewer == null) refreshDiscovery();
        findViewById(R.id.share).setOnClickListener(v -> startActivity(new Intent(this,ShareActivity.class)));
        findViewById(R.id.practice).setOnClickListener(v -> open(ViewerClient.PRACTICE));
        findViewById(R.id.source).setOnClickListener(v -> saveSource());
    }

    private void renderIdentity() {
        showingShare = ScreenShareService.running || StandbyService.requested(this);
        renderSharing(showingShare,ScreenShareService.controlling);
        if(StandbyService.requested(this))renderStandby();
        root.removeCallbacks(shareCheck);
        if (started && showingShare && viewer == null) root.postDelayed(shareCheck,800);
    }

    private void renderStandby(){
        ((TextView)home.findViewById(R.id.sharingInfo)).setText(StandbyService.running()?
            StandbyService.stateLabel():R.string.standby_access);
        ((Button)home.findViewById(R.id.stopSharing)).setText(R.string.standby_end);
    }
    // Render the status without starting capture or opening any connections.
    void renderSharing(boolean sharing, boolean touch) {
        String role = DeviceLabels.role(this);
        ((TextView)home.findViewById(R.id.localRole)).setText(getString(
            sharing ? R.string.local_sharing_role : R.string.local_role,role));
        ((TextView)home.findViewById(R.id.localName)).setText(DeviceLabels.local(this));
        home.findViewById(R.id.editLocal).setVisibility(sharing ? View.GONE : View.VISIBLE);
        ((TextView)home.findViewById(R.id.shareGuide)).setText(getString(R.string.local_share,role));
        home.findViewById(R.id.shareGuide).setVisibility(sharing ? View.GONE : View.VISIBLE);
        home.findViewById(R.id.sharingBanner).setVisibility(sharing ? View.VISIBLE : View.GONE);
        home.findViewById(R.id.stopSharing).setEnabled(true);
        ((Button)home.findViewById(R.id.stopSharing)).setText(R.string.stop_share);
        ((TextView)home.findViewById(R.id.sharingInfo)).setText(getString(R.string.local_active,role,
            getString(touch ? R.string.touch_mode : R.string.watch_mode)));
        ((Button)home.findViewById(R.id.share)).setText(sharing ? R.string.local_manage : R.string.share_title);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        renderIdentity();
        if (viewer != null && !practicing) {
            viewer.onResume();
            viewer.evaluateJavascript("window.dispatchEvent(new Event('alpha-resumed'))",null);
        }
        refreshDiscovery();
    }
    @Override protected void onStop() {
        started = false;
        root.removeCallbacks(shareCheck);
        stopDiscovery();
        if (viewer != null && !practicing) viewer.onPause();
        super.onStop();
    }
    void stopDiscovery() {
        if (discovery != null) discovery.close();
        discovery = null;
    }
    private void refreshDiscovery() {
        stopDiscovery();
        if (!started || viewer != null || isFinishing()) return;
        deviceList.reset();
        renderHosts(true, java.util.Collections.emptyList());
        discovery = new HostDiscovery(this, this::renderInventory);
        discovery.start();
    }
    void renderHosts(boolean vpn, List<HostDiscovery.Computer> devices) {
        renderInventory(vpn, devices, vpn ? "announced" : "vpn", "");
    }
    void renderInventory(boolean vpn, List<HostDiscovery.Computer> devices,String state,String registeredAs) {
        URI own = ScreenShareService.running || StandbyService.running() ? HostAddress.parse(ShareEngine.link()) : null;
        deviceList.render(vpn, devices, own, state, registeredAs);
    }

    private void open(URI origin) {
        open(origin, "", false);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void open(URI origin, String name, boolean readOnly) {
        if (viewer != null) return;
        destination = name.isEmpty() ? DeviceLabels.shortHost(origin) : name;
        stopDiscovery();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
        practicing = origin.equals(ViewerClient.PRACTICE);
        WebView web = new WebView(this);
        viewer = web;
        web.setBackgroundColor(0xff0b1019);
        web.setSaveEnabled(false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        web.setKeepScreenOn(!practicing);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new ViewerClient(getAssets(), origin, this::saveSource,
            DeviceLabels.role(this), name, readOnly));
        if (!practicing) files.attach(web, origin);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView from,
                    android.webkit.ValueCallback<Uri[]> reply, FileChooserParams settings) {
                if (viewer != web || from != web || practicing) return false;
                return files.pick(web, reply);
            }
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (viewer != web || fullScreen != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                fullScreen = view;
                leaveFull = callback;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController bars = getWindow().getInsetsController();
                    bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(WindowInsets.Type.systemBars());
                }
            }
            @Override public void onHideCustomView() { exitFullScreen(); }
        });
        home.setVisibility(View.GONE);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.requestFocus();
        web.loadUrl(origin.toString());
    }

    private void exitFullScreen() {
        if (fullScreen == null) return;
        root.removeView(fullScreen);
        fullScreen = null;
        if (Build.VERSION.SDK_INT >= 30) getWindow().getInsetsController().show(WindowInsets.Type.systemBars());
        WebChromeClient.CustomViewCallback callback = leaveFull;
        leaveFull = null;
        callback.onCustomViewHidden();
    }

    private void goBack() {
        if (viewer == null) { finish(); return; }
        if (fullScreen != null) { exitFullScreen(); return; }
        WebView active = viewer;
        active.evaluateJavascript(
            "(()=>{const x=document.querySelector('#remoteKeys[open] .rkClose');" +
            "if(x){x.click();return true} return false})()", dismissed -> {
            if (viewer != active || isFinishing() || "true".equals(dismissed)) return;
            if (practicing) { disconnect(); return; }
            new AlertDialog.Builder(this).setTitle(R.string.quit)
                .setMessage(getString(R.string.quit_target,destination))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.leave, (dialog, which) -> disconnect()).show();
        });
    }
    private void disconnect() {
        WebView old = viewer;
        if (old == null) return;
        exitFullScreen();
        files.detach();
        viewer = null;
        // Let the existing pagehide handler retire the peer and log out.
        old.loadUrl("about:blank");
        root.removeView(old);
        root.postDelayed(old::destroy, 700);
        home.setVisibility(View.VISIBLE);
        renderIdentity();
        home.findViewById(R.id.form).requestFocus();
        refreshDiscovery();
    }

    boolean sharingHome() {
        return viewer==null && home!=null && home.isShown() && home.findViewById(R.id.sharingBanner).isShown();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        SharingWindow.focusChanged(this,focused);
        if (!focused && viewer != null) {
            // A DeX window can lose focus without the activity being paused.
            viewer.evaluateJavascript("window.dispatchEvent(new Event('blur'))", null);
        }
    }
    @Override protected void onDestroy() {
        SharingWindow.focusChanged(this,false);
        started = false;
        root.removeCallbacks(shareCheck);
        stopDiscovery();
        disconnect();
        files.shutdown();
        super.onDestroy();
    }

    private void saveSource() {
        sourcePicker.launch("AlphaRemote-source.zip");
    }
    private void writeSource(Uri uri) {
        if (uri == null) return;
        new Thread(() -> {
            try (InputStream in = getAssets().open("source.zip");
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException();
                byte[] block = new byte[16384];
                int n;
                while ((n = in.read(block)) != -1) out.write(block, 0, n);
            } catch (IOException | SecurityException e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.save_failed, Toast.LENGTH_LONG).show());
            }
        }).start();
    }
}
