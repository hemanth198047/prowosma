package com.prowosma.backend.automationx.vault;

import com.prowosma.backend.automationx.vault.VaultModels.*;
import com.prowosma.backend.integration.OutboundUrlPolicy;
import com.prowosma.backend.service.ActivityLogService;
import com.prowosma.backend.service.FieldEncryptionService;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Credential vault and approved-destination list for automations (workspace administrators only; the route is on the admin-only list).
 * Secrets are encrypted with the platform's field encryption; if that key isn't set the vault refuses to store anything instead of keeping plain text.
 */
@Service
public class AutomationVault {
    private static final Pattern HEADER = Pattern.compile("^[A-Za-z][A-Za-z0-9-]{1,40}$");
    private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "content-type", "transfer-encoding", "connection", "cookie", "set-cookie", "user-agent", "upgrade", "te", "expect");
    private static final Pattern IP_LITERAL = Pattern.compile("^(\\d{1,3}\\.){3}\\d{1,3}$|.*:.*");
    private final MongoTemplate mongo; private final FieldEncryptionService crypto; private final ActivityLogService log; private final OutboundHttp.Dns dns;

    public AutomationVault(MongoTemplate mongo, FieldEncryptionService crypto, ActivityLogService log, OutboundHttp.Dns dns) { this.mongo = mongo; this.crypto = crypto; this.log = log; this.dns = dns; }

    private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }
    private static ResponseStatusException conflict(String m) { return new ResponseStatusException(HttpStatus.CONFLICT, m); }
    private static String s(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    static boolean under(String path, String prefix) { return "/".equals(prefix) || path.equals(prefix) || path.startsWith(prefix.endsWith("/") ? prefix : prefix + "/"); }

    public Map<String, Object> status() { return Map.of("encryptionActive", crypto.isActive(), "note", crypto.isActive() ? "Secrets are encrypted at rest." : "The platform encryption key is not set, so secrets cannot be stored. Set ENCRYPTION_KEY first."); }

    // ── secrets ──────────────────────────────────────────────────────────────
    public Map<String, Object> view(Secret x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", x.getId()); m.put("name", x.getName()); m.put("value", "••••••••"); m.put("allowedDestinationIds", x.getAllowedDestinationIds()); m.put("version", x.getVersion());
        m.put("rotateEveryDays", x.getRotateEveryDays()); m.put("rotatedAt", x.getRotatedAt()); m.put("lastUsedAt", x.getLastUsedAt());
        m.put("rotationDue", x.getRotateEveryDays() != null && x.getRotatedAt() != null && x.getRotatedAt().plus(x.getRotateEveryDays(), ChronoUnit.DAYS).isBefore(Instant.now()));
        return m;
    }

    public List<Map<String, Object>> secrets(String org) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Secret x : mongo.find(Query.query(Criteria.where("organizationId").is(org)).with(Sort.by("name")).limit(200), Secret.class)) out.add(view(x));
        return out;
    }

    private void checkValue(String v) {
        if (v.length() < 8 || v.length() > 4096) throw bad("A secret must be 8 to 4,096 characters.");
        for (char c : v.toCharArray()) if (c < ' ' || c == 127) throw bad("A secret can't contain line breaks or control characters.");
    }

    private List<String> scope(String org, Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) {
            String id = s(o);
            if (id.isEmpty() || out.contains(id)) continue;
            if (mongo.count(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Destination.class) == 0) throw bad("A destination in the scope doesn't exist.");
            out.add(id);
        }
        return out;
    }

    private Integer rotation(Object v) {
        if (v == null || s(v).isEmpty()) return null;
        int n; try { n = Integer.parseInt(s(v)); } catch (NumberFormatException e) { throw bad("Rotation reminder is a whole number of days."); }
        if (n < 1 || n > 730) throw bad("Rotation reminder is between 1 and 730 days.");
        return n;
    }

    public Map<String, Object> createSecret(String org, String by, Map<String, Object> b) {
        if (!crypto.isActive()) throw conflict("The platform encryption key is not set, so secrets cannot be stored.");
        String name = s(b.get("name")), value = s(b.get("value"));
        if (name.isEmpty() || name.length() > 60) throw bad("Give the secret a name of up to 60 characters.");
        if (mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("name").regex("^" + Pattern.quote(name) + "$", "i")), Secret.class)) throw conflict("A secret with that name exists.");
        if (mongo.count(Query.query(Criteria.where("organizationId").is(org)), Secret.class) >= 100) throw bad("At most 100 secrets.");
        checkValue(value);
        Secret x = new Secret(); x.setOrganizationId(org); x.setName(name); x.setEncryptedValue(crypto.encrypt(value)); x.setAllowedDestinationIds(scope(org, b.get("allowedDestinationIds")));
        x.setRotateEveryDays(rotation(b.get("rotateEveryDays"))); x.setRotatedAt(Instant.now()); x.setCreatedAt(Instant.now()); x.setCreatedBy(by);
        mongo.save(x);
        log.log("AUTOMATION_SECRET", x.getId(), name, "CREATED", null, "version 1", by);
        return view(x);
    }

    /** Changes the value (rotation: version goes up, the old value is gone), the scope or the reminder. */
    public Map<String, Object> updateSecret(String org, String by, String id, Map<String, Object> b) {
        Secret x = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Secret.class);
        if (x == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That secret doesn't exist.");
        String action = "UPDATED";
        if (b.get("value") != null && !s(b.get("value")).isEmpty()) {
            if (!crypto.isActive()) throw conflict("The platform encryption key is not set, so secrets cannot be stored.");
            checkValue(s(b.get("value")));
            x.setEncryptedValue(crypto.encrypt(s(b.get("value")))); x.setVersion(x.getVersion() + 1); x.setRotatedAt(Instant.now()); action = "ROTATED";
        }
        if (b.containsKey("allowedDestinationIds")) {
            List<String> sc = scope(org, b.get("allowedDestinationIds"));
            for (Destination d : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("secretId").is(id)), Destination.class)) if (!sc.contains(d.getId())) throw conflict("The destination '" + d.getName() + "' uses this secret. Unlink it there first.");
            x.setAllowedDestinationIds(sc);
        }
        if (b.containsKey("rotateEveryDays")) x.setRotateEveryDays(rotation(b.get("rotateEveryDays")));
        mongo.save(x);
        log.log("AUTOMATION_SECRET", id, x.getName(), action, null, "version " + x.getVersion(), by);
        return view(x);
    }

    public void deleteSecret(String org, String by, String id) {
        Secret x = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Secret.class);
        if (x == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That secret doesn't exist.");
        if (mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("secretId").is(id)), Destination.class)) throw conflict("A destination still uses this secret. Unlink it first.");
        mongo.remove(x);
        log.log("AUTOMATION_SECRET", id, x.getName(), "DELETED", null, null, by);
    }

    /** The plain value, for the moment of a call only. Refused unless the destination is in the secret's scope. */
    String use(String org, Destination d) {
        Secret x = mongo.findOne(Query.query(Criteria.where("_id").is(d.getSecretId()).and("organizationId").is(org)), Secret.class);
        if (x == null) throw new IllegalStateException("The destination's secret is missing.");
        if (!x.getAllowedDestinationIds().contains(d.getId())) throw new IllegalStateException("The secret isn't allowed for this destination.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(x.getId())), new org.springframework.data.mongodb.core.query.Update().set("lastUsedAt", Instant.now()), Secret.class);
        try { return crypto.decrypt(x.getEncryptedValue()); } catch (RuntimeException e) { throw new IllegalStateException("The secret couldn't be read."); }
    }

    // ── destinations ─────────────────────────────────────────────────────────
    public List<Destination> destinations(String org) { return mongo.find(Query.query(Criteria.where("organizationId").is(org)).with(Sort.by("name")).limit(100), Destination.class); }

    private void fill(String org, Destination d, Map<String, Object> b, boolean creating) {
        if (creating || b.containsKey("name")) { String n = s(b.get("name")); if (n.isEmpty() || n.length() > 60) throw bad("Give the destination a name of up to 60 characters."); d.setName(n); }
        if (creating) {
            URI u;
            try { u = OutboundUrlPolicy.parseHttps(s(b.get("url")), "The address"); } catch (IllegalArgumentException e) { throw bad(e.getMessage()); }
            String host = u.getHost().toLowerCase(Locale.ROOT);
            if (u.getRawQuery() != null || u.getRawFragment() != null) throw bad("The address can't have a query or fragment.");
            if (IP_LITERAL.matcher(host).matches() || !host.contains(".") || host.equals("localhost") || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".localdomain") || host.endsWith(".lan")) throw bad("Use the public host name (an address like 10.0.0.1, localhost or an internal name is never allowed).");
            int port = u.getPort() == -1 ? 443 : u.getPort();
            if (port != 443 && port < 1024) throw bad("Port " + port + " isn't allowed.");
            String prefix = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
            try { OutboundHttp.checkPath(prefix); } catch (IllegalArgumentException e) { throw bad("The path in the address is not acceptable."); }
            d.setHost(host); d.setPort(port); d.setPathPrefix(prefix.length() > 1 && prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix);
            if (mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("host").is(host).and("port").is(port).and("pathPrefix").is(d.getPathPrefix())), Destination.class)) throw conflict("That destination is already registered.");
        }
        if (creating || b.containsKey("methods")) {
            List<String> ms = new ArrayList<>();
            if (b.get("methods") instanceof List<?> l) for (Object o : l) { String m = s(o).toUpperCase(Locale.ROOT); if (!OutboundHttp.METHODS.contains(m)) throw bad("Methods are GET, POST, PUT or PATCH."); if (!ms.contains(m)) ms.add(m); }
            if (ms.isEmpty()) ms.add("POST");
            d.setMethods(ms);
        }
        if (b.containsKey("secretId")) {
            String sid = s(b.get("secretId"));
            if (sid.isEmpty()) { d.setSecretId(null); d.setAuthType(null); d.setHeaderName(null); }
            else {
                Secret x = mongo.findOne(Query.query(Criteria.where("_id").is(sid).and("organizationId").is(org)), Secret.class);
                if (x == null) throw bad("That secret doesn't exist.");
                if (d.getId() == null || !x.getAllowedDestinationIds().contains(d.getId())) throw bad("Add this destination to the secret's allowed destinations first.");
                String at = s(b.get("authType")).toUpperCase(Locale.ROOT);
                if (!Set.of("BEARER", "HEADER").contains(at)) throw bad("Send the secret as BEARER or HEADER.");
                if ("HEADER".equals(at)) { String h = s(b.get("headerName")); if (!HEADER.matcher(h).matches() || FORBIDDEN_HEADERS.contains(h.toLowerCase(Locale.ROOT))) throw bad("Choose an ordinary header name such as X-Api-Key."); d.setHeaderName(h); } else d.setHeaderName(null);
                d.setSecretId(sid); d.setAuthType(at);
            }
        }
        if (b.get("enabled") instanceof Boolean e) d.setEnabled(e);
    }

    public Destination createDestination(String org, String by, Map<String, Object> b) {
        if (mongo.count(Query.query(Criteria.where("organizationId").is(org)), Destination.class) >= 50) throw bad("At most 50 destinations.");
        Destination d = new Destination(); d.setOrganizationId(org); d.setCreatedBy(by); d.setCreatedAt(Instant.now());
        Map<String, Object> first = new LinkedHashMap<>(b); first.remove("secretId");   // a secret can only be linked after the destination has an id the secret allows
        fill(org, d, first, true);
        verify(d);                                       // registration is refused unless the host resolves only to public addresses
        mongo.save(d);
        log.log("AUTOMATION_DESTINATION", d.getId(), d.getName(), "REGISTERED", null, d.getHost() + ":" + d.getPort() + d.getPathPrefix(), by);
        return d;
    }

    public Destination updateDestination(String org, String by, String id, Map<String, Object> b) {
        Destination d = owned(org, id);
        fill(org, d, b, false);
        mongo.save(d);
        log.log("AUTOMATION_DESTINATION", id, d.getName(), "UPDATED", null, d.isEnabled() ? "enabled" : "disabled", by);
        return d;
    }

    public Destination reverify(String org, String by, String id) {
        Destination d = owned(org, id); verify(d); mongo.save(d);
        log.log("AUTOMATION_DESTINATION", id, d.getName(), "VERIFIED", null, null, by);
        return d;
    }

    private void verify(Destination d) {
        InetAddress[] all;
        try { all = dns.resolve(d.getHost()); } catch (java.net.UnknownHostException e) { throw bad("The host couldn't be found. Check the spelling."); }
        if (all == null || all.length == 0) throw bad("The host couldn't be found.");
        for (InetAddress a : all) if (OutboundUrlPolicy.isInternal(a) || OutboundHttp.isMetadata(a)) throw bad("That host points at a private or internal address, so it can't be approved.");
        d.setVerifiedAt(Instant.now());
    }

    public void deleteDestination(String org, String by, String id) {
        Destination d = owned(org, id);
        if (mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("actions.config.destinationId").is(id)), com.prowosma.backend.model.Automation.class)) throw conflict("A rule still uses this destination. Remove it from the rule first.");
        for (Secret x : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("allowedDestinationIds").is(id)), Secret.class)) { x.getAllowedDestinationIds().remove(id); mongo.save(x); }
        mongo.remove(d);
        log.log("AUTOMATION_DESTINATION", id, d.getName(), "REMOVED", null, null, by);
    }

    private Destination owned(String org, String id) {
        Destination d = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Destination.class);
        if (d == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That destination doesn't exist.");
        return d;
    }
}
