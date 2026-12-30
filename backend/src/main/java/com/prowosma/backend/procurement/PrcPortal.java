package com.prowosma.backend.procurement;

import com.prowosma.backend.auth.Totp;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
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
 * PRC-001 supplier portal, phase one: invitation-only supplier users who can see the RFQs they were invited to, send in a quote, and see their own purchase orders.
 *
 * Isolation: a portal session is an opaque random token (only its SHA-256 is stored) that is read from the X-Supplier-Token header by the portal endpoints alone.
 * It is not a JWT, so every staff endpoint treats it as "no login"; and a staff login is never looked at by the portal endpoints.
 * Every query carries both the workspace and the supplier of the session, and a record of another supplier answers 404 exactly like one that doesn't exist.
 * Nothing is e-mailed from here: the invite link is shown once to the buyer, who sends it.
 */
@Service
public class PrcPortal {
    static final String USERS = "prc_portal_users", SESSIONS = "prc_portal_sessions", SETTINGS = "prc_portal_settings";
    static final int MAX_FAILS = 5, LOCK_MINUTES = 15, SESSION_HOURS = 8, INVITE_DAYS = 7;
    private static final SecureRandom RNG = new SecureRandom();
    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final MongoTemplate mongo; private final OpsStore store; private final PasswordEncoder encoder; private final PrcSourcing sourcing;

    public PrcPortal(MongoTemplate mongo, OpsStore store, PasswordEncoder encoder, PrcSourcing sourcing) { this.mongo = mongo; this.store = store; this.encoder = encoder; this.sourcing = sourcing; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String token() { byte[] b = new byte[32]; RNG.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static String hash(String t) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(t.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
    private static OpsException denied() { return new OpsException(HttpStatus.UNAUTHORIZED, "PORTAL_LOGIN_REQUIRED", "Please sign in again."); }
    private void audit(String org, String supplierId, String who, String action, String note) {
        mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", org).append("module", "procurement").append("type", "portal").append("refId", supplierId).append("action", action).append("by", who).append("at", new Date()).append("note", note == null ? null : note), "ops_audit");
    }

    // ───────────── the buyer's side ─────────────
    public boolean requireMfa(String org) { Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org)), Document.class, SETTINGS); return d != null && Boolean.TRUE.equals(d.getBoolean("requireMfa")); }

    public Map<String, Object> saveSettings(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        boolean on = Boolean.parseBoolean(str(b.get("requireMfa")));
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("requireMfa", on).set("by", c.email()), SETTINGS);
        store.audit(c, "procurement", "portal", c.org(), "PORTAL_MFA_" + (on ? "REQUIRED" : "OPTIONAL"), null);
        return Map.of("requireMfa", on);
    }

    private PrcSupplier supplier(OpsContext.Ctx c, String id) {
        PrcSupplier s = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PrcSupplier.class);
        if (s == null) throw OpsException.notFound("supplier");
        return s;
    }

    /** Invites one person at an approved supplier. The link is returned once and only its hash is kept. Inviting again replaces the unused link. */
    public Map<String, Object> invite(OpsContext.Ctx c, String supplierId, Map<String, Object> b) {
        c.requireManager();
        PrcSupplier s = supplier(c, supplierId);
        if (!"APPROVED".equals(s.getStatus())) throw OpsException.conflict("SUPPLIER_NOT_APPROVED", "Only an approved supplier can be given portal access.");
        String email = str(b.get("email")).toLowerCase(Locale.ROOT);
        if (!email.matches("[^@\\s]{1,64}@[^@\\s]{1,200}\\.[^@\\s]{2,20}") || email.length() > 254) throw OpsException.invalid("INVALID_EMAIL", "Enter the person's e-mail address.");
        String t = token();
        Document existing = mongo.findOne(Query.query(org(c.org()).and("supplierId").is(supplierId).and("email").is(email)), Document.class, USERS);
        Date exp = new Date(System.currentTimeMillis() + INVITE_DAYS * 86400_000L);
        if (existing != null && "ACTIVE".equals(existing.getString("status"))) throw OpsException.conflict("ALREADY_ACTIVE", "This person already has portal access.");
        String uid = existing != null ? existing.getString("_id") : UUID.randomUUID().toString();
        mongo.upsert(Query.query(Criteria.where("_id").is(uid)), new Update().set("organizationId", c.org()).set("supplierId", supplierId).set("email", email).set("status", "INVITED").set("inviteHash", hash(t)).set("inviteExpires", exp).set("invitedBy", c.email()).set("failed", 0).unset("lockedUntil").setOnInsert("createdAt", new Date()), USERS);
        store.audit(c, "procurement", "portal", supplierId, "PORTAL_INVITED", email);
        return Map.of("userId", uid, "email", email, "expiresAt", exp, "invite", Map.of("org", c.org(), "token", t, "path", "/supplier-portal?org=" + c.org() + "&invite=" + t));
    }

    public List<Map<String, Object>> users(OpsContext.Ctx c, String supplierId) {
        c.requireManager(); supplier(c, supplierId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c.org()).and("supplierId").is(supplierId)).with(Sort.by("email")), Document.class, USERS)) {
            Map<String, Object> m = new LinkedHashMap<>(); for (String k : List.of("_id", "email", "status", "inviteExpires", "lastLoginAt", "failed", "lockedUntil", "totpEnabled", "createdAt")) if (d.get(k) != null) m.put("_id".equals(k) ? "id" : k, d.get(k));
            out.add(m);
        }
        return out;
    }

    /** Cuts access at once: the user can't sign in and every session of theirs stops working on its next request. */
    public Map<String, Object> disable(OpsContext.Ctx c, String supplierId, String userId) {
        c.requireManager();
        long n = mongo.updateFirst(Query.query(org(c.org()).and("_id").is(userId).and("supplierId").is(supplierId)), new Update().set("status", "DISABLED").unset("inviteHash"), USERS).getModifiedCount();
        if (n != 1 && mongo.findOne(Query.query(org(c.org()).and("_id").is(userId).and("supplierId").is(supplierId)), Document.class, USERS) == null) throw OpsException.notFound("portal user");
        mongo.remove(Query.query(Criteria.where("userId").is(userId)), SESSIONS);
        store.audit(c, "procurement", "portal", supplierId, "PORTAL_DISABLED", userId);
        return Map.of("status", "DISABLED");
    }

    // ───────────── the supplier's side ─────────────
    public Map<String, Object> accept(String org, String invite, String password) {
        if (invite.isEmpty() || org.isEmpty()) throw OpsException.invalid("INVALID_INVITE", "This invitation isn't valid.");
        if (password.length() < 12 || password.length() > 128 || password.chars().noneMatch(Character::isLetter) || password.chars().noneMatch(Character::isDigit)) throw OpsException.invalid("WEAK_PASSWORD", "Use 12 to 128 characters with letters and numbers.");
        Document u = mongo.findOne(Query.query(org(org).and("inviteHash").is(hash(invite)).and("status").is("INVITED")), Document.class, USERS);
        if (u == null || u.getDate("inviteExpires") == null || u.getDate("inviteExpires").before(new Date())) throw OpsException.invalid("INVALID_INVITE", "This invitation isn't valid or has expired. Ask your buyer for a new one.");
        // single use: only one request can flip INVITED -> ACTIVE
        long n = mongo.updateFirst(Query.query(Criteria.where("_id").is(u.getString("_id")).and("status").is("INVITED").and("inviteHash").is(hash(invite))), new Update().set("status", "ACTIVE").set("passwordHash", encoder.encode(password)).unset("inviteHash").unset("inviteExpires").set("acceptedAt", new Date()), USERS).getModifiedCount();
        if (n != 1) throw OpsException.invalid("INVALID_INVITE", "This invitation isn't valid or has expired. Ask your buyer for a new one.");
        audit(org, u.getString("supplierId"), u.getString("email"), "PORTAL_ACCEPTED", null);
        return Map.of("email", u.getString("email"), "status", "ACTIVE");
    }

    public Map<String, Object> login(String org, String email, String password, String code) {
        String e = email.toLowerCase(Locale.ROOT);
        Document u = mongo.findOne(Query.query(org(org).and("email").is(e).and("status").is("ACTIVE")), Document.class, USERS);
        OpsException bad = new OpsException(HttpStatus.UNAUTHORIZED, "LOGIN_FAILED", "The e-mail, password or code isn't right, or the account is locked.");
        if (u == null) { encoder.matches(password, "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5BWn8mLZkz8JYV3Z0xYv0o5e8f0Wy"); throw bad; }
        Date lock = u.getDate("lockedUntil");
        if (lock != null && lock.after(new Date())) throw bad;
        boolean ok = encoder.matches(password, u.getString("passwordHash"));
        long step = -1;
        if (ok && Boolean.TRUE.equals(u.getBoolean("totpEnabled"))) {
            OptionalLong m = Totp.matchStep(u.getString("totpSecret"), code, System.currentTimeMillis(), 1);
            Long last = u.getLong("totpLastStep");
            if (m.isEmpty() || (last != null && m.getAsLong() <= last)) ok = false; else step = m.getAsLong();
        }
        if (!ok) {
            Document after = mongo.findAndModify(Query.query(Criteria.where("_id").is(u.getString("_id"))), new Update().inc("failed", 1), FindAndModifyOptions.options().returnNew(true), Document.class, USERS);
            if (after != null && after.get("failed", 0) instanceof Number f && f.intValue() >= MAX_FAILS) {
                mongo.updateFirst(Query.query(Criteria.where("_id").is(u.getString("_id"))), new Update().set("lockedUntil", new Date(System.currentTimeMillis() + LOCK_MINUTES * 60_000L)).set("failed", 0), USERS);
                audit(org, u.getString("supplierId"), e, "PORTAL_LOCKED", null);
            }
            audit(org, u.getString("supplierId"), e, "PORTAL_LOGIN_FAILED", null);
            throw bad;
        }
        Update up = new Update().set("failed", 0).unset("lockedUntil").set("lastLoginAt", new Date());
        if (step >= 0) up.set("totpLastStep", step);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(u.getString("_id"))), up, USERS);
        boolean mfaSetupFirst = requireMfa(org) && !Boolean.TRUE.equals(u.getBoolean("totpEnabled"));
        String t = token();
        mongo.insert(new Document("_id", hash(t)).append("organizationId", org).append("userId", u.getString("_id")).append("supplierId", u.getString("supplierId")).append("email", e).append("setupOnly", mfaSetupFirst).append("expires", new Date(System.currentTimeMillis() + SESSION_HOURS * 3600_000L)), SESSIONS);
        audit(org, u.getString("supplierId"), e, "PORTAL_LOGIN", null);
        return Map.of("token", t, "expiresInHours", SESSION_HOURS, "mfaSetupRequired", mfaSetupFirst);
    }

    /** One signed-in supplier user. */
    public record Who(String org, String supplierId, String userId, String email, boolean setupOnly) {}

    public Who who(String token, boolean allowSetupOnly) {
        if (token == null || token.length() < 20 || token.length() > 100) throw denied();
        Document s = mongo.findOne(Query.query(Criteria.where("_id").is(hash(token))), Document.class, SESSIONS);
        if (s == null || s.getDate("expires").before(new Date())) throw denied();
        Document u = mongo.findOne(Query.query(Criteria.where("_id").is(s.getString("userId")).and("organizationId").is(s.getString("organizationId")).and("status").is("ACTIVE")), Document.class, USERS);
        PrcSupplier sup = u == null ? null : mongo.findOne(Query.query(org(s.getString("organizationId")).and("_id").is(s.getString("supplierId"))), PrcSupplier.class);
        if (u == null || sup == null || !"APPROVED".equals(sup.getStatus())) throw denied();
        boolean setup = Boolean.TRUE.equals(s.getBoolean("setupOnly")) && !Boolean.TRUE.equals(u.getBoolean("totpEnabled"));
        if (setup && !allowSetupOnly) throw new OpsException(HttpStatus.FORBIDDEN, "MFA_REQUIRED", "Your buyer requires a second sign-in step. Set it up first.");
        return new Who(s.getString("organizationId"), s.getString("supplierId"), s.getString("userId"), s.getString("email"), setup);
    }

    public void logout(String token) { mongo.remove(Query.query(Criteria.where("_id").is(hash(token == null ? "" : token))), SESSIONS); }

    public Map<String, Object> mfaSetup(Who w) {
        byte[] raw = new byte[20]; RNG.nextBytes(raw);
        StringBuilder sb = new StringBuilder(); int buf = 0, bits = 0;
        for (byte x : raw) { buf = (buf << 8) | (x & 0xff); bits += 8; while (bits >= 5) { sb.append(B32.charAt((buf >> (bits - 5)) & 31)); bits -= 5; } }
        String secret = sb.toString();
        mongo.updateFirst(Query.query(Criteria.where("_id").is(w.userId()).and("totpEnabled").ne(true)), new Update().set("totpPending", secret), USERS);
        return Map.of("secret", secret, "otpauth", "otpauth://totp/Prowosma%20supplier:" + w.email() + "?secret=" + secret + "&issuer=Prowosma%20supplier");
    }

    public Map<String, Object> mfaEnable(Who w, String code) {
        Document u = mongo.findOne(Query.query(Criteria.where("_id").is(w.userId())), Document.class, USERS);
        if (u == null || u.getString("totpPending") == null) throw OpsException.invalid("NO_SETUP", "Start the set-up first.");
        OptionalLong m = Totp.matchStep(u.getString("totpPending"), code, System.currentTimeMillis(), 1);
        if (m.isEmpty()) throw OpsException.invalid("INVALID_CODE", "That code isn't right.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(w.userId())), new Update().set("totpEnabled", true).set("totpSecret", u.getString("totpPending")).unset("totpPending").set("totpLastStep", m.getAsLong()), USERS);
        audit(w.org(), w.supplierId(), w.email(), "PORTAL_MFA_ENABLED", null);
        return Map.of("totpEnabled", true);
    }

    public Map<String, Object> me(Who w) {
        PrcSupplier s = mongo.findOne(Query.query(org(w.org()).and("_id").is(w.supplierId())), PrcSupplier.class);
        Document u = mongo.findOne(Query.query(Criteria.where("_id").is(w.userId())), Document.class, USERS);
        return Map.of("email", w.email(), "supplier", s == null ? "" : s.getName(), "totpEnabled", u != null && Boolean.TRUE.equals(u.getBoolean("totpEnabled")), "mfaSetupRequired", w.setupOnly());
    }

    // ───────────── what a supplier may see ─────────────
    @SuppressWarnings("unchecked")
    private Map<String, Object> rfqView(Document r, String supplierId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getString("_id")); m.put("number", r.getString("number")); m.put("title", r.getString("title")); m.put("status", r.getString("status")); m.put("closesOn", r.getString("closesOn"));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Document l : (List<Document>) r.get("lines")) lines.add(Map.of("itemId", l.getString("itemId"), "sku", String.valueOf(l.getString("sku")), "name", String.valueOf(l.getString("name")), "quantity", String.valueOf(l.get("quantity") instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue().toPlainString() : l.get("quantity"))));
        m.put("lines", lines);
        for (Document q : (List<Document>) r.getOrDefault("quotes", List.of())) if (supplierId.equals(q.getString("supplierId"))) {
            List<Map<String, Object>> ql = new ArrayList<>(); for (Document x : (List<Document>) q.get("lines")) ql.add(Map.of("itemId", x.getString("itemId"), "unitPrice", String.valueOf(x.get("unitPrice") instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue().toPlainString() : x.get("unitPrice"))));
            m.put("myQuote", Map.of("currency", q.getString("currency"), "validUntil", String.valueOf(q.getString("validUntil")), "leadDays", String.valueOf(q.get("leadDays")), "terms", String.valueOf(q.getString("terms")), "lines", ql));
        }
        return m;
    }

    public List<Map<String, Object>> rfqs(Who w) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document r : mongo.find(Query.query(org(w.org()).and("supplierIds").is(w.supplierId())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), Document.class, PrcSourcing.RFQS)) out.add(rfqView(r, w.supplierId()));
        return out;
    }

    public Map<String, Object> rfq(Who w, String id) {
        Document r = mongo.findOne(Query.query(org(w.org()).and("_id").is(id).and("supplierIds").is(w.supplierId())), Document.class, PrcSourcing.RFQS);
        if (r == null) throw OpsException.notFound("request for quotation");
        return rfqView(r, w.supplierId());
    }

    /** The supplier's quote goes through the same checks as one a buyer types in, always under the session's own supplier. */
    public Map<String, Object> quote(Who w, String id, Map<String, Object> b) {
        rfq(w, id);
        Map<String, Object> body = new HashMap<>();
        for (String k : List.of("currency", "validUntil", "leadDays", "terms", "lines")) body.put(k, b.get(k));
        body.put("supplierId", w.supplierId());
        sourcing.recordQuote(new OpsContext.Ctx(w.org(), "supplier:" + w.email(), OpsContext.PROCUREMENT, true), id, body);
        audit(w.org(), w.supplierId(), w.email(), "PORTAL_QUOTE", id);
        return rfq(w, id);
    }

    private static final Set<String> VISIBLE = Set.of("APPROVED", "PARTIALLY_RECEIVED", "RECEIVED", "CLOSED_SHORT");

    private Map<String, Object> orderView(PrcOrder o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId()); m.put("number", o.getNumber()); m.put("status", o.getStatus()); m.put("currency", o.getCurrency()); m.put("expectedDate", o.getExpectedDate()); m.put("total", o.getTotal().toPlainString());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (PrcOrder.Line l : o.getLines()) {
            Document item = mongo.findOne(Query.query(org(o.getOrganizationId()).and("_id").is(l.getItemId())), Document.class, "inv_items");
            lines.add(Map.of("itemId", l.getItemId(), "sku", item == null ? "" : String.valueOf(item.getString("sku")), "name", item == null ? "" : String.valueOf(item.getString("name")), "quantity", l.getQuantity().toPlainString(), "unitPrice", l.getUnitPrice().toPlainString(), "received", l.getReceived().toPlainString()));
        }
        m.put("lines", lines);
        return m;
    }

    /** Only orders that were approved and sent on: never a draft, one waiting for approval, or one rejected or cancelled before it reached the supplier. */
    public List<Map<String, Object>> orders(Who w) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcOrder o : mongo.find(Query.query(org(w.org()).and("supplierId").is(w.supplierId()).and("status").in(VISIBLE)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), PrcOrder.class)) out.add(orderView(o));
        return out;
    }

    public Map<String, Object> order(Who w, String id) {
        PrcOrder o = mongo.findOne(Query.query(org(w.org()).and("_id").is(id).and("supplierId").is(w.supplierId()).and("status").in(VISIBLE)), PrcOrder.class);
        if (o == null) throw OpsException.notFound("purchase order");
        return orderView(o);
    }
}
