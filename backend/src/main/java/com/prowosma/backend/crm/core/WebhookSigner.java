package com.prowosma.backend.crm.core;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/** Signing of outbound webhook bodies and the checks that stop a webhook from reaching the server's own network. Pure apart from DNS lookups in {@link #hostIsPublic}. */
public final class WebhookSigner {
    private WebhookSigner() {}

    /** HMAC-SHA256 of "timestamp.body", hex-encoded. The receiver recomputes it with the shared secret; the timestamp lets it reject replays. */
    public static String sign(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    /** Plain-language problem with a webhook URL, or null when it is acceptable. Only https, no credentials in the URL, no obvious private hosts. */
    public static String urlProblem(String url) {
        if (url == null || url.isBlank()) return "Enter the address to send events to.";
        URI u;
        try { u = URI.create(url.trim()); } catch (IllegalArgumentException e) { return "That isn't a valid web address."; }
        if (!"https".equalsIgnoreCase(u.getScheme())) return "Webhooks must use https.";
        if (u.getUserInfo() != null) return "Don't put a user name or password in the address.";
        String host = u.getHost();
        if (host == null || host.isBlank()) return "That address has no host.";
        String h = host.toLowerCase();
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal") || !h.contains(".") && !h.contains(":")) return "Webhooks can't point at this server or an internal name.";
        if (isPrivateLiteral(h)) return "Webhooks can't point at a private network address.";
        if (u.getPort() != -1 && (u.getPort() < 1 || u.getPort() > 65535)) return "That port isn't valid.";
        return null;
    }

    static boolean isPrivateLiteral(String host) {
        String h = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
        if (!h.matches("[0-9.]+") && !h.contains(":")) return false;
        try { return isPrivate(InetAddress.getByName(h)); } catch (Exception e) { return true; }
    }

    public static boolean isPrivate(InetAddress a) {
        return a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()
                || (a.getAddress().length == 4 && (a.getAddress()[0] & 0xff) == 100 && (a.getAddress()[1] & 0xc0) == 64)      // 100.64.0.0/10 carrier-grade NAT
                || (a.getAddress().length == 16 && (a.getAddress()[0] & 0xfe) == 0xfc);                                        // fc00::/7 unique local
    }

    /** Resolves the host at send time and refuses private addresses (a name that pointed somewhere public when saved may not later). */
    public static boolean hostIsPublic(String host) {
        try { for (InetAddress a : InetAddress.getAllByName(host)) if (isPrivate(a)) return false; return true; }
        catch (Exception e) { return false; }
    }
}
