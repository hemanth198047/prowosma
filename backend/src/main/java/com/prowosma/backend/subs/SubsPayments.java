package com.prowosma.backend.subs;

import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.bd;

/**
 * Collecting subscription payments through a gateway and telling customers about overdue invoices.
 * Only a test gateway exists. It moves no money. Customer e-mails are plain service notices (no marketing), off until a manager turns them on.
 */
@Service
public class SubsPayments {
    static final String CHARGES = "sb_charges", MAILS = "sb_dunning_mail";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_\\-]{3,80}");
    private final OpsStore store;
    private final SubsService subs;
    private final MailGateway mail;
    private final Map<String, PaymentGateway> gateways = new LinkedHashMap<>();

    public SubsPayments(OpsStore store, SubsService subs, MailGateway mail, List<PaymentGateway> list) {
        this.store = store; this.subs = subs; this.mail = mail; for (PaymentGateway g : list) gateways.put(g.id(), g);
    }

    private Document cfg(OpsContext.Ctx c) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SubsService.CFG); return d == null ? new Document() : d;
    }

    public Map<String, Object> settings(OpsContext.Ctx c) {
        Document d = cfg(c); String g = d.getString("gateway") == null ? "NONE" : d.getString("gateway");
        List<Map<String, Object>> opts = new ArrayList<>(); for (PaymentGateway p : gateways.values()) opts.add(Map.of("id", p.id(), "live", p.live(), "note", p.live() ? "Moves real money." : "Test only: moves no money."));
        return Map.of("gateway", g, "dunningEmails", Boolean.TRUE.equals(d.getBoolean("dunningEmails")), "gateways", opts);
    }

    public Map<String, Object> saveSettings(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Update u = new Update().set("organizationId", c.org());
        if (b.containsKey("gateway")) {
            String g = String.valueOf(b.get("gateway")).toUpperCase(Locale.ROOT);
            if (!g.equals("NONE") && !gateways.containsKey(g)) throw OpsException.invalid("UNKNOWN_GATEWAY", "That gateway isn't available.");
            if (gateways.containsKey(g) && gateways.get(g).live()) throw OpsException.invalid("LIVE_NOT_ALLOWED", "Live gateways can't be switched on from here.");
            u.set("gateway", g);
        }
        if (b.containsKey("dunningEmails")) u.set("dunningEmails", Boolean.TRUE.equals(b.get("dunningEmails")));
        store.mongo().upsert(Query.query(Criteria.where("_id").is(c.org())), u, SubsService.CFG);
        return settings(c);
    }

    private PaymentGateway active(OpsContext.Ctx c) {
        String g = cfg(c).getString("gateway"); if (g == null || g.equals("NONE") || !gateways.containsKey(g)) throw OpsException.conflict("NO_GATEWAY", "No payment gateway is switched on."); return gateways.get(g);
    }

    /** Stores only an opaque token, never a card number. */
    public Map<String, Object> setPaymentMethod(OpsContext.Ctx c, String subId, String ref) {
        c.requireManager(); Document s = store.get(c, SubsService.SUBS, subId, "subscription");
        String r = ref == null ? "" : ref.trim();
        if (r.replaceAll("[\\s-]", "").matches("\\d{13,19}")) throw OpsException.invalid("CARD_NUMBER", "Never type a card number here. Use the token your payment provider gives you.");
        if (!TOKEN.matcher(r).matches()) throw OpsException.invalid("INVALID_METHOD", "A payment method token is 3 to 80 letters, digits, dashes or underscores.");
        String why = active(c).checkMethod(r); if (why != null) throw OpsException.invalid("METHOD_REFUSED", why);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(subId).and("organizationId").is(c.org())), new Update().set("paymentMethodRef", r).set("paymentGateway", active(c).id()), SubsService.SUBS);
        store.audit(c, "subscriptions", "subscription", subId, "PAYMENT_METHOD_SET", s.getString("number"));
        return OpsStore.view(store.get(c, SubsService.SUBS, subId, "subscription"));
    }

    /** One collection attempt for an open invoice. The same attempt can never charge twice. */
    public Map<String, Object> charge(OpsContext.Ctx c, String invoiceId) {
        c.requireManager(); PaymentGateway g = active(c);
        Document inv = store.get(c, SubsService.INV, invoiceId, "invoice");
        if (!"OPEN".equals(inv.getString("status"))) throw OpsException.conflict("NOT_OPEN", "It isn't open.");
        Document s = store.get(c, SubsService.SUBS, inv.getString("subId"), "subscription");
        String ref = s.getString("paymentMethodRef"); if (ref == null || !g.id().equals(s.getString("paymentGateway"))) throw OpsException.conflict("NO_PAYMENT_METHOD", "This subscription has no payment method for the active gateway.");
        BigDecimal owed = bd(inv.get("total")).subtract(bd(inv.get("paid"))); if (owed.signum() <= 0) throw OpsException.conflict("NOTHING_OWED", "Nothing is owed.");
        int attemptNo = ((List<?>) inv.getOrDefault("attempts", List.of())).size() + 1;
        String key = c.org() + ":" + invoiceId + ":" + attemptNo;
        Document claim = new Document("_id", key).append("organizationId", c.org()).append("invoiceId", invoiceId).append("amount", OpsStore.dec(owed)).append("at", new Date()).append("by", c.email());
        try { store.mongo().insert(claim, CHARGES); } catch (DuplicateKeyException e) { throw OpsException.conflict("ATTEMPT_IN_PROGRESS", "This attempt was already made. Reload to see the result."); }
        String cur = inv.getString("currency") == null ? "" : inv.getString("currency");
        PaymentGateway.Result r;
        try { r = g.charge(c.org(), ref, owed, cur, key); } catch (RuntimeException e) { r = new PaymentGateway.Result("FAILED", null, "The gateway could not be reached."); }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().set("status", r.status()).set("reference", r.reference()).set("reason", r.reason()), CHARGES);
        if (r.ok()) subs.pay(c, invoiceId, Map.of("amount", owed.toPlainString(), "reference", r.reference() == null ? "gateway" : r.reference()));
        else subs.failAttempt(c, invoiceId, r.reason());
        Map<String, Object> out = new LinkedHashMap<>(OpsStore.view(store.get(c, SubsService.INV, invoiceId, "invoice"))); out.put("charge", Map.of("status", r.status(), "reason", r.reason() == null ? "" : r.reason()));
        return out;
    }

    /** Applies today's dunning: collects where a payment method exists, e-mails customers (once per step) when turned on, cancels after the last retry. */
    public Map<String, Object> runDunning(OpsContext.Ctx c, String asOf) {
        c.requireManager(); Document d = cfg(c); boolean emails = Boolean.TRUE.equals(d.getBoolean("dunningEmails"));
        boolean gw = d.getString("gateway") != null && !"NONE".equals(d.getString("gateway")) && gateways.containsKey(d.getString("gateway"));
        int charged = 0, declined = 0, mailed = 0, skippedMail = 0, cancelled = 0;
        for (Map<String, Object> step : subs.dunning(c, asOf, false)) {
            String action = String.valueOf(step.get("action")), id = String.valueOf(step.get("invoiceId")); String mailKind = action;
            if (action.equals("RETRY_PAYMENT") && gw) {
                try { Map<String, Object> r = charge(c, id); if ("SUCCEEDED".equals(((Map<?, ?>) r.get("charge")).get("status"))) { charged++; continue; } declined++; mailKind = "FAILED"; } catch (OpsException e) { /* no payment method: fall through to a reminder */ }
            }
            if (action.equals("CANCEL_SUBSCRIPTION")) { cancelled++; mailKind = "CANCEL"; }
            if (emails) { if (notify(c, id, mailKind)) mailed++; else skippedMail++; }
        }
        if (cancelled > 0) subs.dunning(c, asOf, true);
        return Map.of("charged", charged, "declined", declined, "emailed", mailed, "emailsSkipped", skippedMail, "cancelled", cancelled, "emailsOn", emails, "gatewayOn", gw);
    }

    private boolean notify(OpsContext.Ctx c, String invoiceId, String kind) {
        Document i = store.get(c, SubsService.INV, invoiceId, "invoice"); String to = i.getString("customerEmail"); if (to == null || to.isBlank()) return false;
        int attempts = ((List<?>) i.getOrDefault("attempts", List.of())).size();
        try { store.mongo().insert(new Document("_id", c.org() + ":" + invoiceId + ":" + kind + ":" + attempts).append("organizationId", c.org()).append("at", new Date()), MAILS); } catch (DuplicateKeyException e) { return false; }
        String name = HtmlUtils.htmlEscape(String.valueOf(i.getOrDefault("customerName", ""))), num = HtmlUtils.htmlEscape(String.valueOf(i.getString("number")));
        String amt = bd(i.get("total")).subtract(bd(i.get("paid"))).toPlainString() + " " + HtmlUtils.htmlEscape(String.valueOf(i.getOrDefault("currency", "")));
        String subject, body;
        switch (kind) {
            case "FAILED" -> { subject = "We couldn't take your payment for invoice " + i.getString("number"); body = "We tried to collect " + amt + " for invoice " + num + " and it did not go through. Please update your payment details or contact us."; }
            case "CANCEL" -> { subject = "Your subscription has been cancelled"; body = "Invoice " + num + " (" + amt + ") stayed unpaid after our reminders, so the subscription has been cancelled. Contact us if this is a mistake."; }
            default -> { subject = "Reminder: invoice " + i.getString("number") + " is due"; body = "Invoice " + num + " for " + amt + " is due. Please pay it or contact us if you have already done so."; }
        }
        boolean sent = mail.send(to, String.valueOf(i.getOrDefault("customerName", "")), subject, "<p>Hello " + name + ",</p><p>" + body + "</p>");
        if (!sent) store.mongo().remove(Query.query(Criteria.where("_id").is(c.org() + ":" + invoiceId + ":" + kind + ":" + attempts)), MAILS);
        return sent;
    }
}
