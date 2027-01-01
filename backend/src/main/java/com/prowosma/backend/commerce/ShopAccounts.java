package com.prowosma.backend.commerce;

import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.str;

/**
 * Shopper accounts for one storefront: sign-up, sign-in, saved addresses, wishlist, own orders, password reset by e-mail.
 * Guest checkout still works. An account is per store. Orders show in an account only when they were placed while signed in.
 * Sign-up does not verify the e-mail address; a password reset link sent to the address is the only proof of ownership.
 */
@Service
public class ShopAccounts {
    static final String CUSTOMERS = "cm_customers", SESSIONS = "cm_customer_sessions";
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private final OpsStore store;
    private final ShopService shop;
    private final PasswordEncoder encoder;
    private final MailGateway mail;
    @Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;

    public ShopAccounts(OpsStore store, ShopService shop, PasswordEncoder encoder, MailGateway mail) { this.store = store; this.shop = shop; this.encoder = encoder; this.mail = mail; }

    private static String pw(Object o) {
        String p = o == null ? "" : String.valueOf(o); if (p.length() < 10 || p.length() > 128) throw OpsException.invalid("WEAK_PASSWORD", "Use a password of 10 to 128 characters."); return p;
    }
    private static String id(String org, String storeId, String email) { return org + ":" + storeId + ":" + email; }

    private Map<String, Object> session(Document cust) {
        String tok = ShopService.token();
        store.mongo().insert(new Document("_id", ShopService.sha(tok)).append("customerId", cust.getString("_id")).append("storeId", cust.getString("storeId")).append("organizationId", cust.getString("organizationId")).append("expiresAt", new Date(Instant.now().plus(30, ChronoUnit.DAYS).toEpochMilli())), SESSIONS);
        Map<String, Object> out = new LinkedHashMap<>(view(cust)); out.put("session", tok); return out;
    }

    private Map<String, Object> view(Document c) {
        Map<String, Object> v = new LinkedHashMap<>(); for (String k : new String[]{"name", "email", "phone", "addresses", "wishlist"}) v.put(k, c.get(k)); return v;
    }

    public Map<String, Object> register(String slug, Map<String, Object> b) {
        Document s = shop.storeBySlug(slug); String org = s.getString("organizationId");
        if (!str(b.get("website")).isEmpty()) return Map.of("ok", true);
        String email = str(b.get("email")).toLowerCase(Locale.ROOT); if (!EMAIL.matcher(email).matches() || email.length() > 254) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid email address.");
        String name = str(b.get("name")).trim(); if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Enter your name (up to 100 characters).");
        Document c = new Document("_id", id(org, s.getString("_id"), email)).append("organizationId", org).append("storeId", s.getString("_id")).append("email", email).append("name", name).append("phone", str(b.get("phone")))
                .append("pwHash", encoder.encode(pw(b.get("password")))).append("addresses", new ArrayList<Document>()).append("wishlist", new ArrayList<String>()).append("createdAt", new Date()).append("failed", 0);
        try { store.mongo().insert(c, CUSTOMERS); } catch (DuplicateKeyException e) { throw OpsException.conflict("ACCOUNT_EXISTS", "There is already an account for that address. Sign in, or reset the password."); }
        return session(c);
    }

    public Map<String, Object> login(String slug, Map<String, Object> b) {
        Document s = shop.storeBySlug(slug); String email = str(b.get("email")).toLowerCase(Locale.ROOT);
        Document c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id(s.getString("organizationId"), s.getString("_id"), email))), Document.class, CUSTOMERS);
        OpsException bad = OpsException.invalid("BAD_LOGIN", "Wrong email or password.");
        if (c == null) { encoder.matches(str(b.get("password")), "$2a$10$0000000000000000000000000000000000000000000000000000"); throw bad; }
        Date lock = c.getDate("lockedUntil"); if (lock != null && lock.after(new Date())) throw OpsException.conflict("LOCKED", "Too many wrong passwords. Try again in 15 minutes.");
        if (!encoder.matches(str(b.get("password")), c.getString("pwHash"))) {
            int n = c.getInteger("failed", 0) + 1; Update u = new Update().set("failed", n); if (n >= 5) u.set("lockedUntil", new Date(Instant.now().plus(15, ChronoUnit.MINUTES).toEpochMilli())).set("failed", 0);
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), u, CUSTOMERS); throw bad;
        }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), new Update().set("failed", 0).unset("lockedUntil").set("lastLoginAt", new Date()), CUSTOMERS);
        return session(c);
    }

    /** The account behind a session token for this store, or a refusal. */
    public Document who(String slug, String token) {
        Document s = shop.storeBySlug(slug);
        Document ses = token == null || token.length() < 20 ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(ShopService.sha(token)).and("storeId").is(s.getString("_id")).and("expiresAt").gt(new Date())), Document.class, SESSIONS);
        Document c = ses == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(ses.getString("customerId"))), Document.class, CUSTOMERS);
        if (c == null) throw new OpsException(org.springframework.http.HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in.");
        return c;
    }
    public Document whoOrNull(String slug, String token) { if (token == null || token.isBlank()) return null; try { return who(slug, token); } catch (OpsException e) { return null; } }

    public Map<String, Object> logout(String slug, String token) { shop.storeBySlug(slug); if (token != null) store.mongo().remove(Query.query(Criteria.where("_id").is(ShopService.sha(token))), SESSIONS); return Map.of("ok", true); }
    public Map<String, Object> me(String slug, String token) { return view(who(slug, token)); }

    public Map<String, Object> update(String slug, String token, Map<String, Object> b) {
        Document c = who(slug, token); Update u = new Update();
        if (b.containsKey("name")) { String n = str(b.get("name")).trim(); if (n.isEmpty() || n.length() > 100) throw OpsException.invalid("INVALID_NAME", "Enter your name (up to 100 characters)."); u.set("name", n); }
        if (b.containsKey("phone")) { String p = str(b.get("phone")); if (p.length() > 30) throw OpsException.invalid("INVALID_PHONE", "That phone number is too long."); u.set("phone", p); }
        if (b.containsKey("addresses")) {
            List<Document> out = new ArrayList<>(); for (Map<String, Object> a : OpsStore.maps(b.get("addresses"))) { String t = str(a.get("address")).trim(); if (t.isEmpty() || t.length() > 400) throw OpsException.invalid("INVALID_ADDRESS", "An address is 1 to 400 characters."); out.add(new Document("label", str(a.get("label")).length() > 40 ? str(a.get("label")).substring(0, 40) : str(a.get("label"))).append("address", t)); }
            if (out.size() > 5) throw OpsException.invalid("TOO_MANY_ADDRESSES", "Save at most 5 addresses."); u.set("addresses", out);
        }
        if (b.containsKey("password")) { if (!encoder.matches(str(b.get("currentPassword")), c.getString("pwHash"))) throw OpsException.invalid("BAD_PASSWORD", "The current password is wrong."); u.set("pwHash", encoder.encode(pw(b.get("password")))); }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), u, CUSTOMERS);
        return view(store.mongo().findOne(Query.query(Criteria.where("_id").is(c.getString("_id"))), Document.class, CUSTOMERS));
    }

    public List<Map<String, Object>> orders(String slug, String token) {
        Document c = who(slug, token); List<Map<String, Object>> out = new ArrayList<>();
        for (Document o : store.mongo().find(Query.query(Criteria.where("customerId").is(c.getString("_id"))).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")).limit(100), Document.class, ShopService.ORDERS)) {
            Map<String, Object> v = OpsStore.view(o); for (String k : new String[]{"couponId", "warehouseId", "_h_track", "customerId"}) v.remove(k); out.add(v);
        }
        return out;
    }

    public Map<String, Object> wishlist(String slug, String token, String productId, boolean add) {
        Document c = who(slug, token), s = shop.storeBySlug(slug);
        if (add) {
            if (!store.mongo().exists(Query.query(Criteria.where("_id").is(productId).and("storeId").is(s.getString("_id")).and("status").is("ACTIVE")), ShopService.PRODUCTS)) throw OpsException.notFound("product");
            List<?> cur = c.get("wishlist") instanceof List<?> l ? l : List.of(); if (cur.size() >= 100 && !cur.contains(productId)) throw OpsException.conflict("WISHLIST_FULL", "A wishlist holds at most 100 products.");
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), new Update().addToSet("wishlist", productId), CUSTOMERS);
        } else store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), new Update().pull("wishlist", productId), CUSTOMERS);
        return view(store.mongo().findOne(Query.query(Criteria.where("_id").is(c.getString("_id"))), Document.class, CUSTOMERS));
    }

    /** Always the same answer. One mail per account per 10 minutes. The link works once for an hour. */
    public Map<String, Object> forgot(String slug, String emailIn) {
        Document s = shop.storeBySlug(slug); String email = str(emailIn).toLowerCase(Locale.ROOT);
        Document c = email.isEmpty() ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id(s.getString("organizationId"), s.getString("_id"), email))), Document.class, CUSTOMERS);
        if (c != null) {
            Date last = c.getDate("resetRequestedAt");
            if (last == null || last.before(new Date(Instant.now().minus(10, ChronoUnit.MINUTES).toEpochMilli()))) {
                String tok = ShopService.token();
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), new Update().set("resetHash", ShopService.sha(tok)).set("resetExpires", new Date(Instant.now().plus(1, ChronoUnit.HOURS).toEpochMilli())).set("resetRequestedAt", new Date()), CUSTOMERS);
                String link = frontendUrl + "/shop/" + s.getString("slug") + "?reset=" + tok;
                try { mail.send(email, c.getString("name"), "Reset your password", "<p>Someone asked to reset your password at " + HtmlUtils.htmlEscape(s.getString("name")) + ".</p><p><a href=\"" + link + "\">Choose a new password</a></p><p>The link works once, for one hour. If it wasn't you, ignore this mail.</p>"); } catch (RuntimeException ignored) { /* same answer */ }
            }
        }
        return Map.of("ok", true, "message", "If that address has an account, a reset link is on its way.");
    }

    public Map<String, Object> reset(String slug, String token, String password) {
        Document s = shop.storeBySlug(slug); String p = pw(password);
        Document c = token == null || token.length() < 20 ? null : store.mongo().findOne(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("resetHash").is(ShopService.sha(token)).and("resetExpires").gt(new Date())), Document.class, CUSTOMERS);
        if (c == null) throw OpsException.invalid("BAD_LINK", "That link has expired or was already used. Ask for a new one.");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getString("_id"))), new Update().set("pwHash", encoder.encode(p)).unset("resetHash").unset("resetExpires").set("failed", 0).unset("lockedUntil"), CUSTOMERS);
        store.mongo().remove(Query.query(Criteria.where("customerId").is(c.getString("_id"))), SESSIONS);
        return session(store.mongo().findOne(Query.query(Criteria.where("_id").is(c.getString("_id"))), Document.class, CUSTOMERS));
    }
}
