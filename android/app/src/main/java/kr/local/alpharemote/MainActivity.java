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
import android.widget.LinearLayout;
import java.util.List;
import android.widget.EditText;
import android.widget.FrameLayout;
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
            root.removeView(home);
        }
        home = getLayoutInflater().inflate(R.layout.home, root, false);
        home.setVisibility(viewer == null ? View.VISIBLE : View.GONE);
        root.addView(home, 0);
        // Keep the address form readable when a DeX window moves between displays.
        home.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float scale = getResources().getDisplayMetrics().density;
            int gutter = Math.max(Math.round(22 * scale), (r - l - Math.round(440 * scale)) / 2);
            View form = v.findViewById(R.id.form);
            form.setPadding(gutter, form.getPaddingTop(), gutter, form.getPaddingBottom());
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
        if (started && viewer == null) refreshDiscovery();
        findViewById(R.id.share).setOnClickListener(v -> startActivity(new Intent(this,ShareActivity.class)));
        findViewById(R.id.practice).setOnClickListener(v -> open(ViewerClient.PRACTICE));
        findViewById(R.id.source).setOnClickListener(v -> saveSource());
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (viewer != null && !practicing) {
            viewer.onResume();
            viewer.evaluateJavascript("window.dispatchEvent(new Event('alpha-resumed'))",null);
        }
        refreshDiscovery();
    }
    @Override protected void onStop() {
        started = false;
        stopDiscovery();
        if (viewer != null && !practicing) viewer.onPause();
        super.onStop();
    }
    private void stopDiscovery() {
        if (discovery != null) discovery.close();
        discovery = null;
    }
    private void refreshDiscovery() {
        stopDiscovery();
        if (!started || viewer != null || isFinishing()) return;
        renderHosts(true, java.util.Collections.emptyList());
        discovery = new HostDiscovery(this, this::renderHosts);
        discovery.start();
    }
    void renderHosts(boolean vpn, List<HostDiscovery.Computer> devices) {
        LinearLayout list = home.findViewById(R.id.devices);
        TextView status = home.findViewById(R.id.discoveryState);
        list.removeAllViews();
        if (devices.isEmpty()) {
            int message = vpn ? R.string.scanning : R.string.no_vpn;
            if (!status.getText().toString().equals(getString(R.string.scan_empty)) || !vpn) status.setText(message);
            HostDiscovery source = discovery;
            if (vpn && source != null) status.postDelayed(() -> {
                if (source == discovery && list.getChildCount() == 0 &&
                    status.getText().toString().equals(getString(R.string.scanning))) status.setText(R.string.scan_empty);
            }, 15000);
            return;
        }
        status.setText(getString(R.string.found, devices.size()));
        int gap = Math.round(12 * getResources().getDisplayMetrics().density);
        for (HostDiscovery.Computer device : devices) {
            Button row = new Button(this);
            String os = switch (device.platform()) { case "macos" -> "Mac"; case "windows" -> "Windows"; case "android" -> "Android"; case "ios" -> "iOS · 보기 전용"; default -> "Linux"; };
            row.setText(getString(R.string.device_label,device.name(),os,device.address().getHost()));
            row.setTextColor(0xffecf5ff);
            row.setAllCaps(false);
            row.setBackgroundResource(R.drawable.host_entry);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setPadding(gap*2,gap,gap*2,gap);
            row.setOnClickListener(v -> open(device.address()));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
            size.bottomMargin = gap;
            list.addView(row,size);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void open(URI origin) {
        if (viewer != null) return;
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
        web.setWebViewClient(new ViewerClient(getAssets(), origin, this::saveSource));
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
                .setMessage(R.string.quit_detail)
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
        home.findViewById(R.id.form).requestFocus();
        refreshDiscovery();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && viewer != null) {
            // A DeX window can lose focus without the activity being paused.
            viewer.evaluateJavascript("window.dispatchEvent(new Event('blur'))", null);
        }
    }
    @Override protected void onDestroy() {
        started = false;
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
