package com.prowosma.backend.subs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.automationx.vault.VaultModels.Destination;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Stripe in TEST MODE ONLY. It never reports itself as live and it refuses to send anything unless the stored key starts with sk_test_ (checked before any network call),
 * so it cannot move real money. Calls go through an administrator-approved destination for api.stripe.com, so the key stays in the vault and is never seen here.
 * The app holds only a Stripe payment-method id (pm_...), never a card number. Reusable saved cards need a Stripe customer, which is not built.
 */
@Component
public class StripeTestGateway implements PaymentGateway {
    public static final String SETTINGS = "stripe_test_settings", PATH = "/v1/payment_intents", KEY_PREFIX = "sk_test_";
    private static final Set<String> ZERO_DECIMAL = Set.of("BIF", "CLP", "DJF", "GNF", "JPY", "KMF", "KRW", "MGA", "PYG", "RWF", "UGX", "VND", "VUV", "XAF", "XOF", "XPF");
    private static final Set<String> THREE_DECIMAL = Set.of("BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final MongoTemplate mongo; @Autowired(required = false) private OutboundHttp http;
    public StripeTestGateway(MongoTemplate mongo) { this.mongo = mongo; }

    @Override public String id() { return "STRIPE"; }
    @Override public boolean live() { return false; }
    @Override public String note() { return "Stripe TEST mode only: needs an approved api.stripe.com destination with an sk_test_ key in the vault. Live keys are refused and no real money moves."; }

    @Override public String checkMethod(String ref) {
        if (ref != null && ref.matches("pm_[A-Za-z0-9_]{5,80}")) return null;
        return "Stripe payment methods look like pm_... (for example pm_card_visa in test mode). Card numbers are never accepted.";
    }

    // ── which approved destination a workspace uses ──
    public String destinationId(String org) { org.springframework.data.mongodb.core.query.Query q = Query.query(Criteria.where("_id").is(org)); var d = mongo.findOne(q, org.bson.Document.class, SETTINGS); return d == null ? null : d.getString("destinationId"); }

    /** Approved destinations on api.stripe.com this workspace already has (id and name only). */
    public List<Map<String, String>> candidates(String org) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Destination d : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("host").is("api.stripe.com")), Destination.class)) out.add(Map.of("id", d.getId(), "name", String.valueOf(d.getName())));
        return out;
    }

    /** Links the workspace to an approved, verified destination on api.stripe.com that allows POST under /v1. Returns null when fine, or the reason it is refused. */
    public String setDestination(String org, String destinationId) {
        if (destinationId == null || destinationId.isBlank()) { mongo.remove(Query.query(Criteria.where("_id").is(org)), SETTINGS); return null; }
        Destination d = mongo.findOne(Query.query(Criteria.where("_id").is(destinationId).and("organizationId").is(org)), Destination.class);
        if (d == null) return "That destination isn't registered. An administrator must approve api.stripe.com under Automation connections first.";
        if (!"api.stripe.com".equalsIgnoreCase(d.getHost())) return "Only a destination on api.stripe.com can be used for Stripe.";
        if (!d.isEnabled() || d.getVerifiedAt() == null) return "The destination must be switched on and verified.";
        if (!d.getMethods().contains("POST")) return "The destination must allow POST.";
        if (d.getSecretId() == null) return "Store your Stripe test key (sk_test_...) in the vault and attach it to the destination first.";
        String pre = d.getPathPrefix() == null ? "/" : d.getPathPrefix();
        if (!(pre.equals("/") || PATH.equals(pre) || PATH.startsWith(pre.endsWith("/") ? pre : pre + "/"))) return "The destination's path prefix must cover " + PATH + ".";
        mongo.upsert(Query.query(Criteria.where("_id").is(org)), new Update().set("destinationId", destinationId), SETTINGS);
        return null;
    }

    /** Amount in the currency's smallest unit; refuses currencies with three decimals and amounts with too many decimals. */
    public static long minor(BigDecimal amount, String currency) {
        String c = currency == null ? "" : currency.toUpperCase(Locale.ROOT);
        if (!c.matches("[A-Z]{3}") || THREE_DECIMAL.contains(c)) throw new IllegalArgumentException("Currency " + c + " isn't supported for Stripe.");
        int scale = ZERO_DECIMAL.contains(c) ? 0 : 2;
        BigDecimal m = amount.movePointRight(scale);
        if (m.stripTrailingZeros().scale() > 0) throw new IllegalArgumentException("The amount has more decimals than " + c + " allows.");
        if (m.signum() <= 0 || m.compareTo(BigDecimal.valueOf(99_999_999L)) > 0) throw new IllegalArgumentException("The amount is outside what Stripe accepts.");
        return m.setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    @Override public Result charge(String org, String ref, BigDecimal amount, String currency, String key) {
        if (http == null) return new Result("FAILED", null, "Outbound connections are not available on this server.");
        String dest = destinationId(org);
        if (dest == null) return new Result("FAILED", null, "Stripe isn't connected for this workspace: link an approved api.stripe.com destination in Company settings.");
        String bad = checkMethod(ref); if (bad != null) return new Result("FAILED", null, bad);
        long minor;
        try { minor = minor(amount, currency); } catch (IllegalArgumentException | ArithmeticException e) { return new Result("FAILED", null, e.getMessage()); }
        String form = "amount=" + minor + "&currency=" + enc(currency.toLowerCase(Locale.ROOT)) + "&payment_method=" + enc(ref) + "&confirm=true"
                + "&automatic_payment_methods%5Benabled%5D=true&automatic_payment_methods%5Ballow_redirects%5D=never";
        OutboundHttp.Reply r;
        try { r = http.postForm(org, dest, PATH, form, "prowosma-" + sha(key), KEY_PREFIX); }
        catch (IllegalStateException | IllegalArgumentException e) { return new Result("FAILED", null, e.getMessage()); }
        JsonNode j;
        try { j = JSON.readTree(r.body()); } catch (Exception e) { return new Result("FAILED", null, "The answer from Stripe was not understood."); }
        if (r.status() >= 200 && r.status() < 300) {
            if (j.path("livemode").asBoolean(false)) return new Result("FAILED", null, "Stripe answered in live mode. Stop and check the key: this adapter is test-mode only.");
            String st = j.path("status").asText("");
            String pi = j.path("id").asText("");
            if ("succeeded".equals(st) && pi.matches("pi_[A-Za-z0-9_]{5,80}")) return new Result("SUCCEEDED", pi, null);
            if ("requires_action".equals(st) || "requires_confirmation".equals(st)) return new Result("FAILED", null, "The card needs extra customer authentication, which isn't supported here.");
            return new Result("FAILED", null, "The payment was not completed (status " + clip(st) + ").");
        }
        JsonNode e = j.path("error");
        String why = e.path("decline_code").asText(e.path("code").asText(""));
        if (r.status() == 402 || !why.isEmpty()) return new Result("FAILED", null, "Payment declined" + (why.isEmpty() ? "" : " (" + clip(why) + ")") + ".");
        return new Result("FAILED", null, "Stripe refused the request (status " + r.status() + ").");
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static String clip(String s) { s = s == null ? "" : s.replaceAll("[^A-Za-z0-9_ -]", ""); return s.length() > 60 ? s.substring(0, 60) : s; }
    private static String sha(String s) {
        try { byte[] d = MessageDigest.getInstance("SHA-256").digest(String.valueOf(s).getBytes(StandardCharsets.UTF_8)); StringBuilder b = new StringBuilder(); for (int i = 0; i < 20; i++) b.append(String.format("%02x", d[i])); return b.toString(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
