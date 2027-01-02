package com.prowosma.backend.automationx.vault;

import com.prowosma.backend.automationx.vault.VaultModels.*;
import com.prowosma.backend.integration.OutboundUrlPolicy;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.*;

/**
 * The only way an automation reaches the outside world. Deny by default: the call must name a registered, verified, enabled destination and a method and path
 * that destination allows. The host is looked up again at call time and every address must be public, and the connection is made to the address that was
 * checked (so a host that changes its answer between the check and the connection cannot redirect the call inward). Redirects are never followed.
 * The response body is never read or stored. Secrets are added here, at the last step, and appear in no log or message.
 */
@Service
public class OutboundHttp {
    public static final int MAX_BODY = 64 * 1024, MAX_PER_HOUR = 60;
    static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH");

    /** Looks a host up; a bean so tests need no network. */
    public interface Dns { InetAddress[] resolve(String host) throws UnknownHostException; }
    public record Request(InetAddress address, String host, int port, String method, String path, Map<String, String> headers, byte[] body) {}
    /** Sends one prepared request to the given, already-checked address. */
    public interface Transport {
        int send(Request r) throws java.io.IOException;
        /** Sends a GET and returns the status with at most {@link #MAX_REPLY} bytes of the body (DEV-010 read-only provider reads). */
        default Reply get(Request r) throws java.io.IOException { throw new java.io.IOException("Reading a response is not supported by this transport."); }
        /** Sends a POST and returns the status with at most {@link #MAX_REPLY} bytes of the body (payment adapters must read the provider's decision). */
        default Reply post(Request r) throws java.io.IOException { throw new java.io.IOException("Reading a response is not supported by this transport."); }
    }
    public record Reply(int status, String body) {}
    public static final int MAX_REPLY = 512 * 1024;

    private final MongoTemplate mongo; private final AutomationVault vault; private final Dns dns; private final Transport transport;
    public OutboundHttp(MongoTemplate mongo, AutomationVault vault, Dns dns, Transport transport) { this.mongo = mongo; this.vault = vault; this.dns = dns; this.transport = transport; }

    /** Checks a path a rule wants to call. Static text only: no query string (secrets must not travel in URLs that end up in logs). */
    public static void checkPath(String path) {
        if (path == null || path.isEmpty() || path.length() > 300 || !path.startsWith("/")) throw new IllegalArgumentException("The path must start with / and be at most 300 characters.");
        if (path.contains("?") || path.contains("#") || path.contains("\\") || path.contains("//") || path.contains("@") || path.contains("..") || path.contains("%")) throw new IllegalArgumentException("The path can't contain ? # \\ // @ .. or % (put data in the body, never in the address).");
        for (char c : path.toCharArray()) if (c <= ' ' || c == 127) throw new IllegalArgumentException("The path can't contain spaces or control characters.");
    }

    /** Called when a rule is saved: refuses an HTTP action that isn't well-formed or names a destination the workspace hasn't registered. */
    public void checkAction(String org, Map<String, Object> cfg) {
        if (cfg == null) throw new IllegalArgumentException("An HTTP request action needs a destination, method and path.");
        for (String k : cfg.keySet()) if (!Set.of("destinationId", "method", "path", "body", "contentType").contains(k)) throw new IllegalArgumentException("An HTTP request action can't set '" + k + "'. Headers and credentials come from the destination and the vault only.");
        Destination d = dest(org, String.valueOf(cfg.get("destinationId")));
        String m = String.valueOf(cfg.get("method")).toUpperCase(Locale.ROOT);
        if (!METHODS.contains(m)) throw new IllegalArgumentException("Method must be GET, POST, PUT or PATCH.");
        if (!d.getMethods().contains(m)) throw new IllegalArgumentException("The destination '" + d.getName() + "' doesn't allow " + m + ".");
        checkPath(String.valueOf(cfg.get("path")));
        if (!AutomationVault.under(String.valueOf(cfg.get("path")), d.getPathPrefix())) throw new IllegalArgumentException("The path must be under " + d.getPathPrefix() + " for the destination '" + d.getName() + "'.");
        String body = cfg.get("body") == null ? "" : String.valueOf(cfg.get("body"));
        if (body.length() > MAX_BODY) throw new IllegalArgumentException("The body is too large.");
        String ct = cfg.get("contentType") == null ? "application/json" : String.valueOf(cfg.get("contentType"));
        if (!Set.of("application/json", "text/plain").contains(ct)) throw new IllegalArgumentException("Content type is application/json or text/plain.");
    }

    private Destination dest(String org, String id) {
        Destination d = id == null || id.equals("null") ? null : mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Destination.class);
        if (d == null) throw new IllegalArgumentException("That destination isn't registered. An administrator must approve it under Automation connections first.");
        return d;
    }

    /** Sends the request for one rule run. Returns a short summary safe to log. Throws with a message that never contains the address, query, body or any secret. */
    public String call(String org, Map<String, Object> cfg, String interpolatedBody) {
        Destination d = dest(org, String.valueOf(cfg.get("destinationId")));
        if (!d.isEnabled()) throw new IllegalStateException("The destination '" + d.getName() + "' is switched off.");
        if (d.getVerifiedAt() == null) throw new IllegalStateException("The destination '" + d.getName() + "' hasn't been verified.");
        String method = String.valueOf(cfg.get("method")).toUpperCase(Locale.ROOT), path = String.valueOf(cfg.get("path"));
        checkAction(org, cfg);
        byte[] body = interpolatedBody == null ? new byte[0] : interpolatedBody.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (body.length > MAX_BODY) throw new IllegalStateException("The request body is too large.");
        if ("GET".equals(method)) body = new byte[0];

        // at most 60 calls an hour per destination; the counter moves atomically
        Instant now = Instant.now();
        mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getId()).orOperator(Criteria.where("windowStart").is(null), Criteria.where("windowStart").lt(now.minusSeconds(3600)))), new Update().set("windowStart", now).set("callsThisHour", 0), Destination.class);
        var inc = mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getId()).and("callsThisHour").lt(MAX_PER_HOUR)), new Update().inc("callsThisHour", 1), Destination.class);
        if (inc.getModifiedCount() == 0) throw new IllegalStateException("The destination '" + d.getName() + "' has reached its limit of " + MAX_PER_HOUR + " calls an hour.");

        InetAddress target = resolvePublic(d.getHost());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", cfg.get("contentType") == null ? "application/json" : String.valueOf(cfg.get("contentType")));
        if (d.getSecretId() != null) {
            String value = vault.use(org, d);
            if ("BEARER".equals(d.getAuthType())) headers.put("Authorization", "Bearer " + value); else headers.put(d.getHeaderName(), value);
        }
        int status;
        try { status = transport.send(new Request(target, d.getHost(), d.getPort(), method, path, headers, body)); }
        catch (java.io.IOException e) { throw new IllegalStateException(method + " to '" + d.getName() + "' failed: could not connect or no answer in time."); }
        if (status >= 300 && status < 400) throw new IllegalStateException(method + " to '" + d.getName() + "' was answered with a redirect (" + status + "). Redirects are never followed.");
        if (status < 200 || status >= 300) throw new IllegalStateException(method + " to '" + d.getName() + "' returned status " + status + ".");
        return method + " to '" + d.getName() + "' returned " + status;
    }

    /**
     * A read-only GET to a registered destination, returning the body (capped). Same gates as {@link #call}: registered, enabled, verified, GET allowed,
     * path under the destination's prefix and without a query, public addresses only, no redirects, 60 calls an hour, secret added last.
     * Only used by code in this application that parses the answer itself; automations still never see a response body.
     */
    public Reply fetch(String org, String destinationId, String path) {
        Destination d = dest(org, destinationId);
        if (!d.isEnabled()) throw new IllegalStateException("The destination '" + d.getName() + "' is switched off.");
        if (d.getVerifiedAt() == null) throw new IllegalStateException("The destination '" + d.getName() + "' hasn't been verified.");
        if (!d.getMethods().contains("GET")) throw new IllegalStateException("The destination '" + d.getName() + "' doesn't allow GET.");
        checkPath(path);
        if (!AutomationVault.under(path, d.getPathPrefix())) throw new IllegalStateException("The path must be under " + d.getPathPrefix() + " for the destination '" + d.getName() + "'.");
        takeCall(d);
        InetAddress target = resolvePublic(d.getHost());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (d.getSecretId() != null) {
            String value = vault.use(org, d);
            if ("BEARER".equals(d.getAuthType())) headers.put("Authorization", "Bearer " + value); else headers.put(d.getHeaderName(), value);
        }
        Reply r;
        try { r = transport.get(new Request(target, d.getHost(), d.getPort(), "GET", path, headers, new byte[0])); }
        catch (java.io.IOException e) { throw new IllegalStateException("GET to '" + d.getName() + "' failed: could not connect or no answer in time."); }
        if (r == null) throw new IllegalStateException("GET to '" + d.getName() + "' gave no answer.");
        if (r.status() >= 300 && r.status() < 400) throw new IllegalStateException("GET to '" + d.getName() + "' was answered with a redirect (" + r.status() + "). Redirects are never followed.");
        if (r.status() < 200 || r.status() >= 300) throw new IllegalStateException("GET to '" + d.getName() + "' returned status " + r.status() + ".");
        return r;
    }

    /**
     * A POST of a form body to a registered destination, returning the answer (for code in this application that must read the provider's decision, such as the payment adapter).
     * Same gates as {@link #fetch}, plus: POST must be allowed, the stored secret must start with {@code secretMustStartWith} (checked BEFORE anything is sent, so a live key is refused
     * without any network call), and the idempotency key travels as a header. Answers 200-499 are returned to the caller (a declined card is a 402); redirects and 5xx throw.
     */
    public Reply postForm(String org, String destinationId, String path, String formBody, String idempotencyKey, String secretMustStartWith) {
        return postBody(org, destinationId, path, formBody, "application/x-www-form-urlencoded", idempotencyKey, secretMustStartWith);
    }

    /** Same as {@link #postForm} for a body of the given content type (application/json or application/x-www-form-urlencoded). */
    public Reply postBody(String org, String destinationId, String path, String formBody, String contentType, String idempotencyKey, String secretMustStartWith) {
        if (!Set.of("application/json", "application/x-www-form-urlencoded").contains(contentType)) throw new IllegalArgumentException("Unsupported content type.");
        Destination d = dest(org, destinationId);
        if (!d.isEnabled()) throw new IllegalStateException("The destination '" + d.getName() + "' is switched off.");
        if (d.getVerifiedAt() == null) throw new IllegalStateException("The destination '" + d.getName() + "' hasn't been verified.");
        if (!d.getMethods().contains("POST")) throw new IllegalStateException("The destination '" + d.getName() + "' doesn't allow POST.");
        checkPath(path);
        if (!AutomationVault.under(path, d.getPathPrefix())) throw new IllegalStateException("The path must be under " + d.getPathPrefix() + " for the destination '" + d.getName() + "'.");
        if (idempotencyKey != null && !idempotencyKey.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException("Bad idempotency key.");
        byte[] body = (formBody == null ? "" : formBody).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (body.length > MAX_BODY) throw new IllegalStateException("The request body is too large.");
        if (d.getSecretId() == null) throw new IllegalStateException("The destination '" + d.getName() + "' has no stored key.");
        String value = vault.use(org, d);
        if (secretMustStartWith != null && (value == null || !value.startsWith(secretMustStartWith))) throw new IllegalStateException("The key stored for '" + d.getName() + "' is not a test-mode key, so nothing was sent.");
        takeCall(d);
        InetAddress target = resolvePublic(d.getHost());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", contentType); headers.put("Accept", "application/json");
        if (idempotencyKey != null) headers.put("Idempotency-Key", idempotencyKey);
        if ("BEARER".equals(d.getAuthType())) headers.put("Authorization", "Bearer " + value); else headers.put(d.getHeaderName(), value);
        Reply r;
        try { r = transport.post(new Request(target, d.getHost(), d.getPort(), "POST", path, headers, body)); }
        catch (java.io.IOException e) { throw new IllegalStateException("POST to '" + d.getName() + "' failed: could not connect or no answer in time."); }
        if (r == null) throw new IllegalStateException("POST to '" + d.getName() + "' gave no answer.");
        if (r.status() >= 300 && r.status() < 400) throw new IllegalStateException("POST to '" + d.getName() + "' was answered with a redirect (" + r.status() + "). Redirects are never followed.");
        if (r.status() >= 500 || r.status() < 200) throw new IllegalStateException("POST to '" + d.getName() + "' returned status " + r.status() + ".");
        return r;
    }

    private void takeCall(Destination d) {
        Instant now = Instant.now();
        mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getId()).orOperator(Criteria.where("windowStart").is(null), Criteria.where("windowStart").lt(now.minusSeconds(3600)))), new Update().set("windowStart", now).set("callsThisHour", 0), Destination.class);
        var inc = mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getId()).and("callsThisHour").lt(MAX_PER_HOUR)), new Update().inc("callsThisHour", 1), Destination.class);
        if (inc.getModifiedCount() == 0) throw new IllegalStateException("The destination '" + d.getName() + "' has reached its limit of " + MAX_PER_HOUR + " calls an hour.");
    }

    /** Every address the host resolves to must be public; returns the one to connect to. */
    InetAddress resolvePublic(String host) {
        InetAddress[] all;
        try { all = dns.resolve(host); } catch (UnknownHostException e) { throw new IllegalStateException("The destination's host could not be resolved."); }
        if (all == null || all.length == 0) throw new IllegalStateException("The destination's host could not be resolved.");
        for (InetAddress a : all) if (OutboundUrlPolicy.isInternal(a) || isMetadata(a)) throw new IllegalStateException("The destination's host resolves to a private or internal address, so the call was blocked.");
        return all[0];
    }

    static boolean isMetadata(InetAddress a) {
        byte[] b = a.getAddress();
        if (b.length == 4) return (b[0] & 0xff) == 169 && (b[1] & 0xff) == 254;
        // IPv4-mapped IPv6 (::ffff:a.b.c.d) must be judged by the IPv4 part
        boolean mapped = true; for (int i = 0; i < 10; i++) if (b[i] != 0) mapped = false;
        if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) { int f = b[12] & 0xff, s = b[13] & 0xff; return f == 127 || f == 10 || f == 0 || (f == 169 && s == 254) || (f == 172 && s >= 16 && s <= 31) || (f == 192 && s == 168); }
        return false;
    }
}
