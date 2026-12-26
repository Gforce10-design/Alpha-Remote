package kr.local.alpharemote;

import android.content.ContentResolver;
import android.net.Uri;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The APK has no storage permission. Only documents picked in Android are accessible. */
final class ViewerFiles {
    private final ComponentActivity activity;
    private final ActivityResultLauncher<String[]> uploadPicker;
    private final ActivityResultLauncher<String> destination;
    private ValueCallback<Uri[]> upload;
    private WebView active;
    private Save save;
    private boolean choosing;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    ViewerFiles(ComponentActivity activity) {
        this.activity = activity;
        uploadPicker = activity.registerForActivityResult(
            new ActivityResultContracts.OpenMultipleDocuments(), this::chosen);
        destination = activity.registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/octet-stream"), this::selected);
    }

    boolean pick(WebView web, ValueCallback<Uri[]> reply) {
        if (web != active || upload != null || choosing || save != null) return false;
        upload = reply;
        choosing = true;
        uploadPicker.launch(new String[]{"*/*"});
        return true;
    }
    private void chosen(List<Uri> documents) {
        choosing = false;
        ValueCallback<Uri[]> callback = upload;
        upload = null;
        if (callback == null) return;
        Uri[] selected = documents.stream().filter(uri ->
            ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())).toArray(Uri[]::new);
        callback.onReceiveValue(selected.length == 0 ? null : selected);
    }

    void attach(WebView web, URI host) {
        active = web;
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)) return;
        String origin = host.resolve("/").toString().replaceFirst("/$", "");
        WebViewCompat.addWebMessageListener(web, "alphaRemoteSave", Collections.singleton(origin),
            (view, message, source, mainFrame, reply) -> {
                if (!mainFrame || view != active || !origin.equals(source.toString())) return;
                if (message.getType() == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                    byte[] block = message.getArrayBuffer();
                    if (save == null || save.stream == null || block.length > 65536 || save.busy) {
                        reply.postMessage("error");
                        return;
                    }
                    Save item = save;
                    item.busy = true;
                    writer.execute(() -> {
                        try {
                            item.stream.write(block);
                            item.written += block.length;
                            activity.runOnUiThread(() -> {
                                if (save != item) return;
                                item.busy = false;
                                reply.postMessage("ok");
                            });
                        } catch (IOException e) { activity.runOnUiThread(() -> stop(item, "error")); }
                    });
                    return;
                }
                String action = message.getData();
                if ("cancel".equals(action)) { stop(save, null); return; }
                if ("finish".equals(action) && save != null && !save.busy && save.stream != null) {
                    stop(save, save.expected < 0 || save.written == save.expected ? "ok" : "error");
                    return;
                }
                if (choosing || save != null || upload != null) { reply.postMessage("error"); return; }
                try {
                    JSONObject metadata = new JSONObject(action);
                    String name = metadata.getString("name").replaceAll("[/\\\\\\p{Cntrl}]", "_");
                    if (name.isEmpty() || name.length() > 255 || name.equals(".") || name.equals("..")) {
                        reply.postMessage("error");
                        return;
                    }
                    save = new Save(reply, metadata.optLong("size", -1));
                    choosing = true;
                    destination.launch(name);
                } catch (Exception e) {
                    save = null;
                    choosing = false;
                    reply.postMessage("error");
                }
            });
    }
    private static final class Save {
        final JavaScriptReplyProxy reply;
        final long expected;
        long written;
        OutputStream stream;
        boolean busy;
        Save(JavaScriptReplyProxy answer, long size) { reply = answer; expected = size; }
    }
    private void selected(Uri target) {
        choosing = false;
        Save item = save;
        if (item == null) return;
        if (target == null || !ContentResolver.SCHEME_CONTENT.equals(target.getScheme())) {
            stop(item, "cancel");
            return;
        }
        item.busy = true;
        writer.execute(() -> {
            try {
                item.stream = activity.getContentResolver().openOutputStream(target);
                if (item.stream == null) throw new IOException();
                activity.runOnUiThread(() -> {
                    if (save != item) return;
                    item.busy = false;
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) item.reply.postMessage("ok");
                });
            } catch (IOException | SecurityException e) { activity.runOnUiThread(() -> stop(item, "error")); }
        });
    }
    private void stop(Save item, String status) {
        if (item == null || save != item) return;
        save = null;
        WebView web = active;
        writer.execute(() -> {
            boolean closed = true;
            try { if (item.stream != null) item.stream.close(); } catch (IOException e) { closed = false; }
            String result = closed ? status : "error";
            if (status != null) activity.runOnUiThread(() -> {
                if (web == null || active != web) return;
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) item.reply.postMessage(result);
            });
        });
    }
    void detach() {
        active = null;
        stop(save, null);
        if (upload != null) { upload.onReceiveValue(null); upload = null; }
    }
    void shutdown() { detach(); writer.shutdown(); }
}
