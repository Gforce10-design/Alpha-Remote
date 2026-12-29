package kr.local.alpharemote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.media.projection.MediaProjectionConfig;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class ShareActivity extends ComponentActivity {
    private final ActivityResultLauncher<String> notifications = registerForActivityResult(
        new ActivityResultContracts.RequestPermission(), this::notificationResult);
    void notificationResult(boolean granted) {
        if (granted) requestProjection();
        else {
            consumeTouchChoice();
            status.setText(R.string.need_notifications);
        }
    }
    private void requestProjection() {
        requesting = true;
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        Intent capture = Build.VERSION.SDK_INT>=34 ?
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) :
            manager.createScreenCaptureIntent();
        prompt.launch(capture);
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean preparing, requesting;
    private TextView status;
    private EditText field;
    private CheckBox control;
    private Button start, stop, access;
    // One choice belongs to one projection request. The Activity may survive
    // cancellation, stopping from the notification, or the device locking.
    boolean consumeTouchChoice() {
        boolean chosen = control.isChecked();
        control.setChecked(false);
        return chosen;
    }
    private final ActivityResultLauncher<Intent> prompt = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), this::projectionResult);
    void projectionResult(ActivityResult result) {
        requesting = false;
        boolean requestedTouch = consumeTouchChoice();
        if (result.getResultCode()!=Activity.RESULT_OK || result.getData()==null) {
            field.getText().clear();
            status.setText(R.string.share_cancelled);
            return;
        }
        CharBuffer chars = CharBuffer.wrap(field.getText());
        ByteBuffer utf = StandardCharsets.UTF_8.encode(chars);
        byte[] once=new byte[utf.remaining()];
        utf.get(once);
        if (utf.hasArray()) Arrays.fill(utf.array(), (byte)0);
        field.getText().clear();
        boolean enabled = requestedTouch && RemoteTouch.available();
        if (once.length < 8 || once.length > 1024 || !ScreenShareService.stage(once,enabled)) {
            Arrays.fill(once,(byte)0);
            status.setText(R.string.share_cancelled);
            return;
        }
        try {
            startForegroundService(new Intent(this,ScreenShareService.class)
                .putExtra("capture",result.getData()));
        } catch (RuntimeException e) {
            ScreenShareService.cancelPending();
            status.setText(R.string.share_cancelled);
        }
    }
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this,900);
        }
    };
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.share);
        ((TextView)findViewById(R.id.shareDirection)).setText(getString(R.string.share_role,DeviceLabels.role(this)));
        ((TextView)findViewById(R.id.shareDevice)).setText(DeviceLabels.local(this));
        field=findViewById(R.id.sharePass);
        status=findViewById(R.id.shareState);
        start=findViewById(R.id.shareStart);
        stop=findViewById(R.id.shareStop);
        control=findViewById(R.id.touchConsent);
        access=findViewById(R.id.access);
        access.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.touch_permission).setMessage(R.string.touch_explanation)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.accessibility_settings,(dialog,which) ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))).show());
        start.setOnClickListener(v -> {
            String current = ShareEngine.phase();
            if ("cert-limit".equals(current)) return;
            switch (current.startsWith("cert-") ? "error" : current) {
            case "error":
            case "https-required":
            case "off":
                if (preparing) return;
                preparing = true;
                start.setEnabled(false);
                ShareEngine.work.execute(() -> {
                    if (!"off".equals(ShareEngine.phase())) ShareEngine.stop();
                    ShareEngine.prepare(getNoBackupFilesDir().getAbsolutePath()+"/alpha-node");
                    runOnUiThread(() -> { preparing=false; render(); });
                });
                break;
            case "login":
                Uri uri = Uri.parse(ShareEngine.link());
                if ("https".equals(uri.getScheme()) && "login.tailscale.com".equals(uri.getHost()))
                    startActivity(new Intent(Intent.ACTION_VIEW,uri));
                break;
            case "ready":
                if (field.getText().length()<8) { field.setError(getString(R.string.short_password)); return; }
                if (control.isChecked() && !RemoteTouch.available()) {
                    status.setText(R.string.touch_not_ready);return;
                }
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS);
                else requestProjection();
                break;
            default:break;
            }
        });
        findViewById(R.id.lowerShare).setOnClickListener(v -> {
            if (ScreenShareService.running && hasWindowFocus()) moveTaskToBack(true);
        });
        stop.setOnClickListener(v -> {
            field.getText().clear();
            control.setChecked(false);
            if (!stopService(new Intent(this,ScreenShareService.class))) ShareEngine.work.execute(ShareEngine::stop);
        });
    }
    private void render() {
        if (isFinishing() || isDestroyed() || preparing) return;
        String phase=ShareEngine.phase();
        boolean sharing=phase.equals("sharing") || phase.equals("connected") || ScreenShareService.running;
        boolean ready=phase.equals("ready") && !sharing;
        field.setVisibility(ready?View.VISIBLE:View.GONE);
        control.setVisibility(ready?View.VISIBLE:View.GONE);
        access.setVisibility(ready&&!RemoteTouch.available()?View.VISIBLE:View.GONE);
        start.setVisibility(sharing?View.GONE:View.VISIBLE);
        findViewById(R.id.lowerShare).setVisibility(sharing ? View.VISIBLE : View.GONE);
        findViewById(R.id.lowerHint).setVisibility(sharing && ScreenShareService.controlling &&
            isInMultiWindowMode() ? View.VISIBLE : View.GONE);
        boolean retry = phase.equals("error") || phase.equals("https-required") ||
                (phase.startsWith("cert-") && !phase.equals("cert-limit"));
        start.setEnabled(!requesting && (ready||phase.equals("login")||phase.equals("off")||retry));
        stop.setVisibility(phase.equals("off")?View.GONE:View.VISIBLE);
        start.setText(retry?R.string.retry_setup:ready?R.string.request_share:phase.equals("login")?R.string.sign_in:R.string.prepare_share);
        if (sharing) {
            status.setText(getString(phase.equals("connected")?R.string.share_connected:R.string.share_waiting,
                ShareEngine.link(), getString(ScreenShareService.controlling ? R.string.touch_mode:R.string.watch_mode)));
        } else {
            status.setText(switch(phase) {
                case "ready" -> R.string.share_ready;
                case "login" -> R.string.share_login;
                case "https-required" -> R.string.share_https;
                case "certifying" -> R.string.https_checking;
                case "cert-limit" -> R.string.https_limit;
                case "cert-name" -> R.string.https_name;
                case "cert-clock" -> R.string.https_clock;
                case "cert-storage" -> R.string.https_storage;
                case "cert-format" -> R.string.https_format;
                case "cert-trust" -> R.string.https_trust;
                case "cert-network" -> R.string.https_network;
                case "cert-denied" -> R.string.https_denied;
                case "cert-account" -> R.string.https_account;
                case "cert-order" -> R.string.https_order;
                case "cert-challenge" -> R.string.https_challenge;
                case "cert-timeout" -> R.string.https_timeout;
                case "cert-provider" -> R.string.https_provider;
                case "cert-unavailable" -> R.string.https_unavailable;
                case "error" -> R.string.share_error;
                case "starting" -> R.string.share_loading;
                default -> R.string.share_intro;
            });
        }
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        SharingWindow.focusChanged(this,focused);
    }
    @Override protected void onResume() { super.onResume(); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onDestroy() {
        SharingWindow.focusChanged(this,false);
        field.getText().clear();
        if (isFinishing() && !ScreenShareService.running && !ScreenShareService.hasPending())
            ShareEngine.work.execute(ShareEngine::stop);
        super.onDestroy();
    }
}
