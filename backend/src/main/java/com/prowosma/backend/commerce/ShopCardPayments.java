package com.prowosma.backend.commerce;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.prowosma.backend.subs.PaymentGateway;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Paying a web order by card through a gateway. Only a test gateway exists (no money moves). The shop never sees a card number:
 * the browser would hand over a token from the provider's own card form. Each order allows 5 attempts; an attempt can never charge twice.
 */
@Service
public class ShopCardPayments {
    static final String CHARGES = "cm_charges";
    private final OpsStore store;
    private final ShopService shop;
    private final Map<String, PaymentGateway> gateways = new LinkedHashMap<>();

    public ShopCardPayments(OpsStore store, ShopService shop, List<PaymentGateway> list) { this.store = store; this.shop = shop; for (PaymentGateway g : list) gateways.put(g.id(), g); }

    public Map<String, Object> setCardGateway(OpsContext.Ctx c, String storeId, String gateway) {
        c.requireManager(); store.get(c, ShopService.STORES, storeId, "store"); String g = gateway == null ? "NONE" : gateway.toUpperCase(Locale.ROOT);
        if (!g.equals("NONE") && !gateways.containsKey(g)) throw OpsException.invalid("UNKNOWN_GATEWAY", "That gateway isn't available.");
        if (gateways.containsKey(g) && gateways.get(g).live()) throw OpsException.invalid("LIVE_NOT_ALLOWED", "Live gateways can't be switched on from here.");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(storeId).and("organizationId").is(c.org())), new Update().set("cardGateway", g), ShopService.STORES);
        store.audit(c, "commerce", "store", storeId, "CARD_GATEWAY", g);
        return Map.of("cardGateway", g, "live", gateways.containsKey(g) && gateways.get(g).live());
    }

    /** Public: pay one's own order. Needs the order number, the tracking code and the e-mail used at checkout. */
    public Map<String, Object> pay(String slug, Map<String, Object> b) {
        Document s = shop.storeBySlug(slug); String g = s.getString("cardGateway");
        if (g == null || "NONE".equals(g) || !gateways.containsKey(g)) throw OpsException.conflict("CARD_OFF", "This shop doesn't take card payments yet.");
        PaymentGateway gw = gateways.get(g);
        Document o = store.mongo().findOne(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("number").is(str(b.get("number"))).and("_h_track").is(ShopService.sha(str(b.get("trackingCode"))))), Document.class, ShopService.ORDERS);
        if (o == null || !str(b.get("email")).toLowerCase(Locale.ROOT).equals(o.get("customer", Document.class).getString("email"))) throw OpsException.notFound("order");
        if (!"CARD".equals(o.getString("paymentMethod"))) throw OpsException.conflict("NOT_A_CARD_ORDER", "This order wasn't placed to be paid by card.");
        if (!"PLACED".equals(o.getString("status")) || !"UNPAID".equals(o.getString("paymentStatus"))) throw OpsException.conflict("NOT_PAYABLE", "This order can't be paid now.");
        String ref = str(b.get("paymentMethodRef"));
        if (ref.replaceAll("[\\s-]", "").matches("\\d{13,19}")) throw OpsException.invalid("CARD_NUMBER", "Never type a card number here. Use the payment form's token.");
        String why = gw.checkMethod(ref); if (why != null) throw OpsException.invalid("METHOD_REFUSED", why);
        int attempts = o.getInteger("cardAttempts", 0); if (attempts >= 5) throw OpsException.conflict("TOO_MANY_ATTEMPTS", "Too many payment attempts. Please contact the shop.");
        String key = o.getString("_id") + ":" + (attempts + 1);
        try { store.mongo().insert(new Document("_id", key).append("organizationId", o.getString("organizationId")).append("orderId", o.getString("_id")).append("at", new Date()), CHARGES); } catch (DuplicateKeyException e) { throw OpsException.conflict("ATTEMPT_IN_PROGRESS", "Your payment is being handled. Reload in a moment."); }
        PaymentGateway.Result r;
        try { r = gw.charge(o.getString("organizationId"), ref, bd(o.get("total")), o.getString("currency"), key); } catch (RuntimeException e) { r = new PaymentGateway.Result("FAILED", null, "The payment service could not be reached."); }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().set("status", r.status()).set("reference", r.reference()).set("reason", r.reason()), CHARGES);
        Query guard = Query.query(Criteria.where("_id").is(o.getString("_id")).and("status").is("PLACED").and("paymentStatus").is("UNPAID").and("cardAttempts").is(attempts == 0 ? null : attempts));
        if (attempts == 0) guard = Query.query(new Criteria().andOperator(Criteria.where("_id").is(o.getString("_id")), Criteria.where("status").is("PLACED"), Criteria.where("paymentStatus").is("UNPAID"), new Criteria().orOperator(Criteria.where("cardAttempts").exists(false), Criteria.where("cardAttempts").is(0))));
        if (r.ok()) {
            Update u = new Update().set("paid", dec(bd(o.get("total")))).set("paymentStatus", "PAID").set("cardAttempts", attempts + 1).push("payments", new Document("amount", dec(bd(o.get("total")))).append("reference", r.reference()).append("by", "card:" + gw.id()).append("at", new Date()));
            if (store.mongo().updateFirst(guard, u, ShopService.ORDERS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "This order changed. Reload it.");
            return Map.of("paid", true, "number", o.getString("number"));
        }
        store.mongo().updateFirst(guard, new Update().set("cardAttempts", attempts + 1), ShopService.ORDERS);
        return Map.of("paid", false, "reason", r.reason() == null ? "The payment did not go through." : r.reason(), "attemptsLeft", 4 - attempts);
    }

    /** Puts back the stock of unpaid card orders that nobody paid in time. Run it by hand; nothing runs it on a timer. */
    public Map<String, Object> expireUnpaid(OpsContext.Ctx c, int minutes) {
        c.requireManager(); if (minutes < 15 || minutes > 1440) throw OpsException.invalid("INVALID_MINUTES", "Choose between 15 and 1440 minutes.");
        Date before = new Date(Instant.now().minus(minutes, ChronoUnit.MINUTES).toEpochMilli()); int n = 0;
        for (Document o : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org()).and("status").is("PLACED").and("paymentStatus").is("UNPAID").and("paymentMethod").is("CARD").and("createdAt").lt(before)).limit(200), Document.class, ShopService.ORDERS)) {
            try { shop.setOrderStatus(c, o.getString("_id"), "CANCELLED"); n++; } catch (OpsException ignored) { /* changed meanwhile */ }
        }
        return Map.of("cancelled", n);
    }
}
