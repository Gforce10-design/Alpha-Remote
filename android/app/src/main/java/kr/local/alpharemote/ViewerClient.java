package kr.local.alpharemote;

import android.content.res.AssetManager;
import android.net.Uri;
import android.text.TextUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Supply the fork's UI at the chosen origin. The original viewer still uses fetch()
 * and WebRTC directly. Only HTTPS API requests go to the network. No JS bridge.
 */
final class ViewerClient extends WebViewClient {
    static final URI PRACTICE = URI.create("https://appassets.androidplatform.net/");
    private static final Pattern WEB = Pattern.compile(
        "/(?:[a-zA-Z0-9-]+\\.(?:js|css|svg|png|webmanifest)|i18n/[a-zA-Z-]+\\.json)");
    private static final Pattern DISPLAY = Pattern.compile("/display/[a-zA-Z0-9._%-]+");
    private static String mime(String ext) {
        return switch (ext) {
            case "html" -> "text/html";
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            case "png" -> "image/png";
            case "svg" -> "image/svg+xml";
            case "json" -> "application/json";
            case "webmanifest" -> "application/manifest+json";
            default -> null;
        };
    }
    private final AssetManager assets;
    private final String authority;
    private final boolean practice;
    private final Runnable saveSource;
    private final String sourceLabel, targetLabel;
    private final boolean viewOnly;

    ViewerClient(AssetManager assets, URI origin, Runnable saveSource) {
        this(assets,origin,saveSource,"","",false);
    }

    ViewerClient(AssetManager assets, URI origin, Runnable saveSource,
                 String sourceLabel, String targetLabel, boolean viewOnly) {
        this.assets = assets;
        authority = origin.getRawAuthority();
        practice = origin.equals(PRACTICE);
        this.saveSource = saveSource;
        this.sourceLabel = sourceLabel;
        this.targetLabel = targetLabel;
        this.viewOnly = viewOnly;
    }

    // Only decorate the bundled document. The name isn't a URL parameter or
    // part of the sign-in request. Never interpret a remote name as markup.
    String withRoute(String html) {
        return html.replace("id=\"authRoute\"", "id=\"authRoute\" data-source=\"" +
            TextUtils.htmlEncode(sourceLabel) + "\" data-target=\"" +
            TextUtils.htmlEncode(targetLabel) + "\" data-read-only=\"" + viewOnly + "\"");
    }

    private InputStream assetStream(String asset) throws IOException {
        if (!"web/index.html".equals(asset)) return assets.open(asset);
        try (InputStream in = assets.open(asset); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) data.write(chunk,0,n);
            return new ByteArrayInputStream(withRoute(data.toString("UTF-8")).getBytes(StandardCharsets.UTF_8));
        }
    }
    private boolean sameOrigin(Uri uri) {
        return "https".equals(uri.getScheme()) && authority.equals(uri.getEncodedAuthority());
    }
    private boolean page(String path) {
        return "/".equals(path) || (!practice && path != null && DISPLAY.matcher(path).matches());
    }
    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
        Uri uri = req.getUrl();
        if (!req.isForMainFrame() || !sameOrigin(uri)) return true;
        if ("/source.zip".equals(uri.getEncodedPath()) && req.hasGesture()) {
            saveSource.run();
            return true;
        }
        return !page(uri.getEncodedPath());
    }

    private static WebResourceResponse denied() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
            Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
    @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
        Uri uri = req.getUrl();
        String path = uri.getEncodedPath();
        if (!sameOrigin(uri) || path == null) return denied();
        // Never supply a password, session, or mock response. WebView enforces TLS.
        if (!req.isForMainFrame() && !practice && path.startsWith("/api/")) return null;
        if (!"GET".equals(req.getMethod())) return denied();
        String asset;
        if (req.isForMainFrame() && page(path)) {
            asset = practice ? "practice.html" : "web/index.html";
        } else if (!req.isForMainFrame() && WEB.matcher(path).matches()) {
            asset = "web" + path;
        } else {
            return denied();
        }
        String ext = asset.substring(asset.lastIndexOf('.') + 1);
        String mime = mime(ext);
        if (mime == null) return denied();
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("X-Content-Type-Options", "nosniff");
            return new WebResourceResponse(mime, "png".equals(ext) ? null : "UTF-8",
                200, "OK", headers,
                assetStream(asset));
        } catch (IOException ignored) {
            return denied();
        }
    }
}
