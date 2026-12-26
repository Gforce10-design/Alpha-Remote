package kr.local.alpharemote;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only a Tailscale HTTPS host, never an arbitrary web page or a URL with credentials. */
final class HostAddress {
    private static final String LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final Pattern HOST = Pattern.compile(
        "(?:https://)?(" + LABEL + "\\." + LABEL + "\\.ts\\.net)(?::([0-9]{1,5}))?/?",
        Pattern.CASE_INSENSITIVE);
    static URI parse(String input) {
        Matcher m = HOST.matcher(input.trim());
        if (!m.matches()) return null;
        int port = m.group(2) == null ? 7443 : Integer.parseInt(m.group(2));
        if (port < 1 || port > 65535) return null;
        return URI.create("https://" + m.group(1).toLowerCase(Locale.ROOT)
            + (port == 443 ? "" : ":" + port) + "/");
    }
}
