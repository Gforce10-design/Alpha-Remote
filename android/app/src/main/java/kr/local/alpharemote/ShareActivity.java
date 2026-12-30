package kr.local.alpharemote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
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
import java.util.Arrays;

public final class ShareActivity extends ComponentActivity {
    private final ActivityResultLauncher<String> notifications = registerForActivityResult(
        new ActivityResultContracts.RequestPermission(), this::notificationResult);
    void notificationResult(boolean granted) {
        if (granted && prepared!=null) {
            try {requestProjection();}
            catch (RuntimeException failure) {cancelPreparation();status.setText(R.string.share_cancelled);}
        } else {
            cancelPreparation();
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
    private boolean preparing, requesting, saving;
    private SharedPreferences setup;
    private HostPasswordStore password;
    private Button manage, forget;
    private CheckBox temporary;
    private TextView passwordNote;
    private byte[] prepared;
    private int notice;
    private TextView status;
    private EditText field;
    private CheckBox control;
    private Button start, stop, access;
    private final ActivityResultLauncher<String> standbyNotices=registerForActivityResult(
        new ActivityResultContracts.RequestPermission(), granted->{
            if(granted)configureStandby();
            else inform(R.string.standby_notifications);
        });
    private void inform(int text) {
        if(!isFinishing() && !isDestroyed())
            new AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok,null).show();
    }
    private void showCapabilities() {
        new AlertDialog.Builder(this).setTitle(R.string.window_permission).setMessage(R.string.window_disclosure)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.accessibility_settings,(d,w)->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))).show();
    }
    private void configureStandby() {
        if (StandbyService.requested(this)) {
            StandbyService.stop(this);cancelPreparation();render();return;
        }
        if(lockedForChange() || !StandbyService.supported())return;
        if (!password.configured()) {editPassword();return;}
        if (HostDiscovery.activeVPN(this).isEmpty()) {inform(R.string.standby_vpn);return;}
        if (!StandbyService.registered(this) || ShareEngine.phase().equals("login")) {
            inform(R.string.standby_link);
            if(ShareEngine.phase().equals("off"))prepareNetwork(false);
            return;
        }
        if (!RemoteTouch.available() || !StandbyService.available()) {showCapabilities();return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            standbyNotices.launch(android.Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        if(!StandbyService.notifications(this)){inform(R.string.standby_notifications);return;}
        new AlertDialog.Builder(this).setTitle(R.string.standby_header).setMessage(R.string.standby_disclosure)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.standby_start,(d,w)->{
                if(lockedForChange() || isFinishing() || isDestroyed() ||
                        !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return;
                cancelPreparation();
                if(!StandbyService.enable(this))inform(R.string.standby_fail);
                render();
            }).show();
    }
    // One choice belongs to one projection request. The Activity may survive
    // cancellation, stopping from the notification, or the device locking.
    boolean consumeTouchChoice() {
        boolean chosen = control.isChecked();
        control.setChecked(false);
        return chosen;
    }
    private final ActivityResultLauncher<Intent> prompt = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), this::projectionResult);
    private void cancelPreparation() {
        requesting=false;
        consumeTouchChoice();
        temporary.setChecked(false);
        field.getText().clear();
        HostPasswordEditor.wipe(prepared);
        prepared=null;
    }

    void projectionResult(ActivityResult result) {
        requesting=false;
        boolean requestedTouch=consumeTouchChoice();
        byte[] record=prepared;
        prepared=null;
        temporary.setChecked(false);
        field.getText().clear();
        if (result.getResultCode()!=Activity.RESULT_OK || result.getData()==null || record==null ||
                !ScreenShareService.stage(record,requestedTouch && RemoteTouch.available())) {
            HostPasswordEditor.wipe(record);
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

    private boolean lockedForChange() {
        return requesting || saving || preparing || StandbyService.requested(this) ||
            ScreenShareService.running || ScreenShareService.hasPending();
    }

    private void editPassword() {
        if (!lockedForChange()) HostPasswordEditor.show(this,password.configured(),this::updatePassword);
    }

    private void updatePassword(byte[] value) {
        if (lockedForChange()) {HostPasswordEditor.wipe(value);return;}
        boolean remove=value==null;
        saving=true;
        notice=0;
        render();
        ShareEngine.work.execute(()->{
            byte[] record=null;
            boolean ok=false;
            try {
                if (remove) password.forget();
                else {
                    record=ShareEngine.verifier(value);
                    password.save(record);
                    byte[] check=password.load();
                    try {if (!Arrays.equals(check,record)) throw new IllegalStateException();}
                    finally {HostPasswordEditor.wipe(check);}
                }
                ok=true;
            } catch (Exception failure) { /* Do not log key or credential data. */ }
            finally {HostPasswordEditor.wipe(value);HostPasswordEditor.wipe(record);}
            int result=ok ? (remove?R.string.fixed_removed:R.string.fixed_set) : R.string.fixed_error;
            runOnUiThread(()->{
                if (isFinishing() || isDestroyed()) return;
                saving=false;
                notice=result;
                temporary.setChecked(false);
                render();
            });
        });
    }

    // Only the in-memory verifier crosses the consent dialog. It is never put
    // in an intent, activity state, the clipboard or a viewer preference.
    private void prepareCredential() {
        if (lockedForChange()) return;
        if (!temporary.isChecked() && !password.configured()) {editPassword();return;}
        byte[] once=temporary.isChecked()?HostPasswordEditor.take(field):null;
        if (temporary.isChecked() && once==null) {field.setError(getString(R.string.short_password));return;}
        requesting=true;
        notice=0;
        render();
        ShareEngine.work.execute(()->{
            byte[] candidate=null;
            try {candidate=once==null ? password.load() : ShareEngine.verifier(once);}
            catch (Exception ignored) { /* Fail closed if an old key was lost. */ }
            finally {HostPasswordEditor.wipe(once);}
            byte[] record=candidate;
            runOnUiThread(()->{
                if (isFinishing() || isDestroyed() || !requesting || !"ready".equals(ShareEngine.phase())
                        || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    HostPasswordEditor.wipe(record);
                    cancelPreparation();
                    return;
                }
                if (record==null) {cancelPreparation();notice=R.string.fixed_error;render();return;}
                prepared=record;
                try {
                    if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            !=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS);
                    else requestProjection();
                } catch (RuntimeException e) {cancelPreparation();status.setText(R.string.share_cancelled);}
            });
        });
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this,900);
        }
    };
    private void prepareNetwork(boolean retry) {
        if (lockedForChange()) return;
        preparing=true;
        start.setEnabled(false);
        stop.setEnabled(false);
        status.setText(R.string.share_loading);
        String folder=getNoBackupFilesDir().getAbsolutePath()+"/alpha-node";
        ShareEngine.work.execute(()->{
            String phase=ShareEngine.phase();
            if (retry && !phase.equals("off") && !phase.equals("connected") && !phase.equals("sharing")
                    && !ScreenShareService.running && !ScreenShareService.hasPending()) ShareEngine.stop();
            if ("off".equals(ShareEngine.phase())) ShareEngine.prepare(folder);
            runOnUiThread(()->{ preparing=false;render(); });
        });
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.share);
        ((TextView)findViewById(R.id.shareDirection)).setText(getString(R.string.share_role,DeviceLabels.role(this)));
        ((TextView)findViewById(R.id.shareDevice)).setText(DeviceLabels.local(this));
        password=new HostPasswordStore(getApplicationContext());
        setup=getSharedPreferences("host-setup",MODE_PRIVATE);
        field=findViewById(R.id.sharePass);
        manage=findViewById(R.id.fixedManage);
        forget=findViewById(R.id.fixedForget);
        temporary=findViewById(R.id.temporaryMode);
        passwordNote=findViewById(R.id.fixedState);
        manage.setOnClickListener(v->editPassword());
        forget.setOnClickListener(v->new AlertDialog.Builder(this)
            .setTitle(R.string.fixed_delete).setMessage(R.string.fixed_delete_warning)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.fixed_delete,(d,w)->updatePassword(null)).show());
        temporary.setOnCheckedChangeListener((button,checked)->{
            if (!checked) field.getText().clear();
            field.setVisibility(checked?View.VISIBLE:View.GONE);
        });
        status=findViewById(R.id.shareState);
        start=findViewById(R.id.shareStart);
        stop=findViewById(R.id.shareStop);
        control=findViewById(R.id.touchConsent);
        access=findViewById(R.id.access);
        findViewById(R.id.standbyAccess).setOnClickListener(v->showCapabilities());
        findViewById(R.id.standbyToggle).setOnClickListener(v->configureStandby());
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
                prepareNetwork(!current.equals("off"));
                break;
            case "login":
                Uri uri = Uri.parse(ShareEngine.link());
                if ("https".equals(uri.getScheme()) && "login.tailscale.com".equals(uri.getHost()))
                    startActivity(new Intent(Intent.ACTION_VIEW,uri));
                break;
            case "ready":
                if (control.isChecked() && !RemoteTouch.available()) {
                    status.setText(R.string.touch_not_ready);return;
                }
                prepareCredential();
                break;
            default:break;
            }
        });
        findViewById(R.id.lowerShare).setOnClickListener(v -> {
            if ((ScreenShareService.running || StandbyService.running()) && hasWindowFocus())moveTaskToBack(true);
        });
        stop.setOnClickListener(v -> {
            cancelPreparation();
            if (!stopService(new Intent(this,ScreenShareService.class))) ShareEngine.work.execute(ShareEngine::stop);
        });
        // Reopening a previously configured host may prepare HTTPS. It must
        // never launch a permission dialog, start capture or choose touch.
        if (state==null && !StandbyService.requested(this) && setup.getBoolean("https-completed",false) &&
                password.configured() && "off".equals(ShareEngine.phase()) &&
                !HostDiscovery.activeVPN(this).isEmpty()) {
            render();
            prepareNetwork(false);
        }
    }
    private void render() {
        if (isFinishing() || isDestroyed() || preparing) return;
        String phase=ShareEngine.phase();
        boolean standby=StandbyService.requested(this);
        boolean sharing=phase.equals("sharing") || phase.equals("connected") || ScreenShareService.running;
        findViewById(R.id.standbyPanel).setVisibility(StandbyService.supported() && (standby||!sharing)?View.VISIBLE:View.GONE);
        Button toggle=findViewById(R.id.standbyToggle);
        toggle.setEnabled(standby || !lockedForChange());
        toggle.setText(standby?R.string.standby_end:R.string.standby_start);
        toggle.setBackgroundTintList(android.content.res.ColorStateList.valueOf(standby?0xffaf293a:0xff1c60b1));
        ((TextView)findViewById(R.id.standbySummary)).setText(!standby?R.string.standby_lead:
            StandbyService.running()?StandbyService.stateLabel():R.string.standby_access);
        findViewById(R.id.normalTitle).setVisibility(standby?View.GONE:View.VISIBLE);
        findViewById(R.id.normalSummary).setVisibility(standby||sharing?View.GONE:View.VISIBLE);
        status.setVisibility(standby?View.GONE:View.VISIBLE);
        if(standby) {
            for(int id:new int[]{R.id.shareStart,R.id.shareStop,R.id.access,R.id.touchConsent,
                    R.id.passwordPanel,R.id.temporaryMode,R.id.sharePass})findViewById(id).setVisibility(View.GONE);
            findViewById(R.id.lowerShare).setVisibility(View.VISIBLE);
            findViewById(R.id.lowerHint).setVisibility(isInMultiWindowMode()?View.VISIBLE:View.GONE);
            ((TextView)findViewById(R.id.shareSafety)).setText(R.string.standby_hint);
            return;
        }
        ((TextView)findViewById(R.id.shareSafety)).setText(R.string.share_safety);
        boolean ready=phase.equals("ready") && !sharing;
        if (ready && !setup.getBoolean("https-completed",false))
            setup.edit().putBoolean("https-completed",true).apply();
        boolean fixed=password.configured();
        boolean available=!lockedForChange();
        findViewById(R.id.passwordPanel).setVisibility(sharing?View.GONE:View.VISIBLE);
        manage.setEnabled(available);
        manage.setText(fixed?R.string.fixed_change:R.string.fixed_create);
        forget.setVisibility(fixed?View.VISIBLE:View.GONE);
        forget.setEnabled(available);
        passwordNote.setText(saving?R.string.fixed_saving:notice!=0?notice:fixed?R.string.fixed_set:R.string.fixed_explanation);
        temporary.setVisibility(ready?View.VISIBLE:View.GONE);
        temporary.setEnabled(available);
        field.setEnabled(available);
        control.setEnabled(available);
        access.setEnabled(available);
        field.setVisibility(ready && temporary.isChecked()?View.VISIBLE:View.GONE);
        control.setVisibility(ready?View.VISIBLE:View.GONE);
        access.setVisibility(ready&&!RemoteTouch.available()?View.VISIBLE:View.GONE);
        start.setVisibility(sharing?View.GONE:View.VISIBLE);
        findViewById(R.id.lowerShare).setVisibility(sharing ? View.VISIBLE : View.GONE);
        findViewById(R.id.lowerHint).setVisibility(sharing && ScreenShareService.controlling &&
            isInMultiWindowMode() ? View.VISIBLE : View.GONE);
        boolean retry = phase.equals("error") || phase.equals("https-required") ||
                (phase.startsWith("cert-") && !phase.equals("cert-limit"));
        start.setEnabled(available && (ready||phase.equals("login")||phase.equals("off")||retry));
        stop.setVisibility(phase.equals("off")?View.GONE:View.VISIBLE);
        stop.setEnabled(sharing || !saving);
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
        cancelPreparation();
        if (isFinishing() && !StandbyService.requested(this) && !ScreenShareService.running && !ScreenShareService.hasPending())
            ShareEngine.work.execute(ShareEngine::stop);
        super.onDestroy();
    }
}
