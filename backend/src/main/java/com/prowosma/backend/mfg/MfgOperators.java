package com.prowosma.backend.mfg;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/**
 * MFG-010 operator identity at the shop-floor terminal. Each operator is one person with their own badge and their own PIN: the badge code is random and shown once (only its hash is kept),
 * the PIN is chosen by the operator at the terminal, never by a manager, and is kept as a hash. A PIN alone opens nothing and nobody shares one. Five wrong tries lock that operator for 15 minutes.
 * A session is tied to the terminal login that opened it, ends after 15 idle minutes or 8 hours, and every start and finish records both the operator and the terminal login.
 */
@Service
public class MfgOperators {
    static final String OPS = "mfg_operators", SESSIONS = "mfg_operator_sessions", SETTINGS = "mfg_settings";
    static final int MAX_FAILS = 5, LOCK_MINUTES = 15, IDLE_MINUTES = 15, MAX_HOURS = 8;
    private static final SecureRandom RNG = new SecureRandom();
    private static final String ALPHA = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final OpsStore store; private final MongoTemplate mongo; private final PasswordEncoder encoder;
    public MfgOperators(OpsStore store, PasswordEncoder encoder) { this.store = store; this.mongo = store.mongo(); this.encoder = encoder; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    static String hash(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
    private static String newBadge() { StringBuilder sb = new StringBuilder("B"); for (int i = 0; i < 15; i++) sb.append(ALPHA.charAt(RNG.nextInt(ALPHA.length()))); return sb.toString(); }
    private static OpsException bad() { return new OpsException(HttpStatus.UNAUTHORIZED, "BADGE_OR_PIN_WRONG", "The badge or PIN isn't right, or this operator is locked or switched off."); }

    // ───────────── setting ─────────────
    public boolean required(OpsContext.Ctx c) { Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS); return d != null && Boolean.TRUE.equals(d.getBoolean("requireOperator")); }

    public Map<String, Object> saveSetting(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        boolean on = Boolean.parseBoolean(str(b.get("requireOperator")));
        if (on && !mongo.exists(Query.query(org(c).and("status").is("ACTIVE").and("pinHash").ne(null)), OPS)) throw OpsException.conflict("NO_OPERATORS", "Add at least one operator who has set a PIN before requiring operator sign-in.");
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("requireOperator", on).set("by", c.email()), SETTINGS);
        store.audit(c, "manufacturing", "operators", c.org(), on ? "OPERATOR_REQUIRED_ON" : "OPERATOR_REQUIRED_OFF", null);
        return Map.of("requireOperator", on);
    }

    // ───────────── managers ─────────────
    public Map<String, Object> create(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String name = str(b.get("name"));
        if (name.length() < 2 || name.length() > 80) throw OpsException.invalid("INVALID_NAME", "Give the operator's name (2 to 80 characters).");
        if (mongo.exists(Query.query(org(c).and("nameKey").is(name.toLowerCase(Locale.ROOT))), OPS)) throw OpsException.conflict("DUPLICATE_NAME", "An operator with that name already exists. Add something to tell them apart.");
        String badge = newBadge();
        Document d = new Document("name", name).append("nameKey", name.toLowerCase(Locale.ROOT)).append("badgeHash", hash(badge)).append("status", "PIN_PENDING").append("failed", 0);
        String emp = str(b.get("employeeRef")); if (!emp.isEmpty()) d.append("employeeRef", emp.length() > 60 ? emp.substring(0, 60) : emp);
        store.insert(c, OPS, d);
        store.audit(c, "manufacturing", "operator", d.getString("_id"), "OPERATOR_ADDED", name);
        return Map.of("id", d.getString("_id"), "name", name, "status", "PIN_PENDING", "badge", badge, "note", "Print this badge code as a barcode or QR now. It can't be shown again. The operator chooses their own PIN at the terminal.");
    }

    public Map<String, Object> reissue(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, OPS, id, "operator");
        String badge = newBadge();
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("badgeHash", hash(badge)).set("failed", 0).unset("lockedUntil"), OPS);
        mongo.remove(Query.query(Criteria.where("operatorId").is(id)), SESSIONS);
        store.audit(c, "manufacturing", "operator", id, "BADGE_REISSUED", d.getString("name"));
        return Map.of("id", id, "badge", badge, "note", "The old badge no longer works.");
    }

    public Map<String, Object> setActive(OpsContext.Ctx c, String id, boolean active) {
        c.requireManager();
        Document d = store.get(c, OPS, id, "operator");
        String next = active ? (d.getString("pinHash") == null ? "PIN_PENDING" : "ACTIVE") : "DISABLED";
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("status", next), OPS);
        if (!active) mongo.remove(Query.query(Criteria.where("operatorId").is(id)), SESSIONS);
        store.audit(c, "manufacturing", "operator", id, active ? "OPERATOR_ENABLED" : "OPERATOR_DISABLED", d.getString("name"));
        return Map.of("id", id, "status", next);
    }

    public List<Map<String, Object>> list(OpsContext.Ctx c) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, OPS, null, Sort.by("name"), 500)) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (String k : List.of("_id", "name", "employeeRef", "status", "failed", "lockedUntil", "lastSeenAt")) if (d.get(k) != null) m.put("_id".equals(k) ? "id" : k, d.get(k));
            out.add(m);
        }
        return out;
    }

    // ───────────── the terminal ─────────────
    private static void checkPinShape(String pin) {
        if (!pin.matches("\\d{6,10}")) throw OpsException.invalid("WEAK_PIN", "A PIN is 6 to 10 digits.");
        boolean same = pin.chars().distinct().count() == 1, asc = true, desc = true;
        for (int i = 1; i < pin.length(); i++) { if (pin.charAt(i) != pin.charAt(i - 1) + 1) asc = false; if (pin.charAt(i) != pin.charAt(i - 1) - 1) desc = false; }
        if (same || asc || desc) throw OpsException.invalid("WEAK_PIN", "Choose a PIN that isn't all the same digit or a run like 123456.");
    }

    private Document byBadge(OpsContext.Ctx c, String badge) { return badge.isEmpty() ? null : mongo.findOne(Query.query(org(c).and("badgeHash").is(hash(badge))), Document.class, OPS); }

    private boolean lockedNow(Document d) { Date l = d.getDate("lockedUntil"); return l != null && l.after(new Date()); }

    private void fail(OpsContext.Ctx c, Document d) {
        Document after = mongo.findAndModify(Query.query(Criteria.where("_id").is(d.getString("_id"))), new Update().inc("failed", 1), org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), Document.class, OPS);
        if (after != null && after.get("failed", 0) instanceof Number n && n.intValue() >= MAX_FAILS) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id"))), new Update().set("lockedUntil", new Date(System.currentTimeMillis() + LOCK_MINUTES * 60_000L)).set("failed", 0), OPS);
            store.audit(c, "manufacturing", "operator", d.getString("_id"), "OPERATOR_LOCKED", d.getString("name"));
        }
        store.audit(c, "manufacturing", "operator", d.getString("_id"), "SIGN_IN_FAILED", c.email());
    }

    /** The operator chooses their PIN (first time, with the badge only) or changes it (with the current PIN). */
    public Map<String, Object> setPin(OpsContext.Ctx c, String badge, String newPin, String currentPin) {
        Document d = byBadge(c, str(badge));
        if (d == null || "DISABLED".equals(d.getString("status")) || lockedNow(d)) throw bad();
        checkPinShape(str(newPin));
        if (d.getString("pinHash") != null) {
            if (!encoder.matches(str(currentPin), d.getString("pinHash"))) { fail(c, d); throw bad(); }
        }
        // first PIN: only one request can take PIN_PENDING -> ACTIVE
        Query q = Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("pinHash").is(d.getString("pinHash")));
        long n = mongo.updateFirst(q, new Update().set("pinHash", encoder.encode(str(newPin))).set("status", "ACTIVE").set("failed", 0).set("pinSetAt", new Date()), OPS).getModifiedCount();
        if (n != 1) throw OpsException.conflict("TRY_AGAIN", "That PIN was just changed. Try again.");
        mongo.remove(Query.query(Criteria.where("operatorId").is(d.getString("_id"))), SESSIONS);
        store.audit(c, "manufacturing", "operator", d.getString("_id"), d.getString("pinHash") == null ? "PIN_SET" : "PIN_CHANGED", c.email());
        return Map.of("status", "ACTIVE");
    }

    public Map<String, Object> openSession(OpsContext.Ctx c, String badge, String pin) {
        Document d = byBadge(c, str(badge));
        if (d == null || !"ACTIVE".equals(d.getString("status")) || lockedNow(d) || d.getString("pinHash") == null) { if (d != null && !lockedNow(d) && "ACTIVE".equals(d.getString("status"))) fail(c, d); throw bad(); }
        if (!encoder.matches(str(pin), d.getString("pinHash"))) { fail(c, d); throw bad(); }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id"))), new Update().set("failed", 0).unset("lockedUntil").set("lastSeenAt", new Date()), OPS);
        byte[] raw = new byte[32]; RNG.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Date now = new Date();
        mongo.insert(new Document("_id", hash(token)).append("organizationId", c.org()).append("operatorId", d.getString("_id")).append("terminalUser", c.email()).append("openedAt", now).append("lastSeen", now), SESSIONS);
        store.audit(c, "manufacturing", "operator", d.getString("_id"), "SIGNED_IN", c.email());
        return Map.of("session", token, "operator", d.getString("name"), "idleMinutes", IDLE_MINUTES);
    }

    public void end(OpsContext.Ctx c, String token) { if (token != null) mongo.remove(Query.query(Criteria.where("_id").is(hash(token)).and("organizationId").is(c.org())), SESSIONS); }

    /** Who is signed in on this terminal login. Null when no session was sent and sign-in isn't required. */
    public Document resolve(OpsContext.Ctx c, String token) {
        if (token == null || token.isBlank()) {
            if (required(c)) throw new OpsException(HttpStatus.FORBIDDEN, "OPERATOR_REQUIRED", "Scan your badge and enter your PIN first.");
            return null;
        }
        OpsException denied = new OpsException(HttpStatus.UNAUTHORIZED, "OPERATOR_SESSION_ENDED", "Scan your badge and enter your PIN again.");
        Document s = mongo.findOne(Query.query(Criteria.where("_id").is(hash(token)).and("organizationId").is(c.org())), Document.class, SESSIONS);
        if (s == null || !c.email().equals(s.getString("terminalUser"))) throw denied;
        long now = System.currentTimeMillis();
        if (now - s.getDate("lastSeen").getTime() > IDLE_MINUTES * 60_000L || now - s.getDate("openedAt").getTime() > MAX_HOURS * 3600_000L) { mongo.remove(Query.query(Criteria.where("_id").is(s.getString("_id"))), SESSIONS); throw denied; }
        Document d = mongo.findOne(Query.query(org(c).and("_id").is(s.getString("operatorId")).and("status").is("ACTIVE")), Document.class, OPS);
        if (d == null) { mongo.remove(Query.query(Criteria.where("_id").is(s.getString("_id"))), SESSIONS); throw denied; }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getString("_id"))), new Update().set("lastSeen", new Date()), SESSIONS);
        return d;
    }
}
