package com.prowosma.backend.subs;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Subscriptions that YOUR business sells to YOUR customers. This is separate from Prowosma's own plan and billing.
 * Plans can be flat, per user, graduated tiers, volume tiers or metered (usage billed after the period). Invoices are created once per subscription and period.
 * No payment provider is connected: payments and failed attempts are recorded by a person, and dunning is a schedule of what is due, with no e-mails sent.
 * Nothing is posted to accounting; revenue recognition is a straight-line schedule shown on screen.
 */
@Service
public class SubsService {
    static final String PLANS = "sb_plans", SUBS = "sb_subs", INV = "sb_invoices", USAGE = "sb_usage", COUPONS = "sb_coupons", EVENTS = "sb_events", CFG = "sb_config";
    private final OpsStore store;
    public SubsService(OpsStore store) { this.store = store; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static BigDecimal m2(BigDecimal b) { return b.setScale(2, RoundingMode.HALF_UP); }
    private static LocalDate d(Object o) { return LocalDate.parse(str(o)); }
    private static LocalDate plus(LocalDate from, String interval) { return "YEAR".equals(interval) ? from.plusYears(1) : from.plusMonths(1); }

    // ───────────── plans, coupons, settings ─────────────
    public Map<String, Object> savePlan(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document p = id == null ? new Document("code", text(b, "code", 30, true).toUpperCase(Locale.ROOT)) : store.get(c, PLANS, id, "plan");
        p.put("name", text(b, "name", 100, true)); p.put("interval", oneOf(b, "interval", Set.of("MONTH", "YEAR"), "MONTH")); p.put("currency", text(b, "currency", 3, true).toUpperCase(Locale.ROOT));
        String model = oneOf(b, "model", Set.of("FLAT", "PER_USER", "TIERED", "VOLUME", "METERED"), null); p.put("model", model);
        p.put("price", dec(Optional.ofNullable(num(b.get("price"), "Price", 2, true, false)).orElse(BigDecimal.ZERO)));
        p.put("trialDays", Optional.ofNullable(num(b.get("trialDays"), "Trial days", 0, true, false)).orElse(BigDecimal.ZERO).intValue());
        List<Document> tiers = new ArrayList<>(); BigDecimal last = BigDecimal.ZERO;
        for (Map<String, Object> t : maps(b.get("tiers"))) {
            BigDecimal up = t.get("upTo") == null || str(t.get("upTo")).isEmpty() ? null : num(t.get("upTo"), "Tier limit", 0, false, true);
            if (up != null && up.compareTo(last) <= 0) throw OpsException.invalid("INVALID_TIERS", "Tier limits must go up.");
            if (up == null && tiers.size() > 0 && tiers.get(tiers.size() - 1).get("upTo") == null) throw OpsException.invalid("INVALID_TIERS", "Only the last tier can be open-ended.");
            tiers.add(new Document("upTo", up == null ? null : dec(up)).append("unitPrice", dec(num(t.get("unitPrice"), "Tier price", 4, true, true)))); if (up != null) last = up;
        }
        if ((model.equals("TIERED") || model.equals("VOLUME")) && tiers.isEmpty()) throw OpsException.invalid("TIERS_REQUIRED", "Add at least one tier.");
        p.put("tiers", tiers);
        if (model.equals("METERED")) { p.put("meterUnit", text(b, "meterUnit", 30, true)); p.put("includedUnits", dec(Optional.ofNullable(num(b.get("includedUnits"), "Included units", 2, true, false)).orElse(BigDecimal.ZERO))); p.put("unitPrice", dec(num(b.get("unitPrice"), "Price per unit", 4, true, true))); }
        List<Document> add = new ArrayList<>(); for (Map<String, Object> a : maps(b.get("addons"))) add.add(new Document("code", text(a, "code", 30, true).toUpperCase(Locale.ROOT)).append("name", text(a, "name", 80, true)).append("price", dec(num(a.get("price"), "Add-on price", 2, true, true)))); p.put("addons", add);
        p.put("active", !Boolean.FALSE.equals(b.get("active")));
        try { if (id == null) store.insert(c, PLANS, p); else store.save(PLANS, p); } catch (DuplicateKeyException e) { throw OpsException.conflict("CODE_EXISTS", "A plan with that code exists."); }
        return OpsStore.view(p);
    }
    public List<Map<String, Object>> plans(OpsContext.Ctx c) { return OpsStore.views(store.list(c, PLANS, null, Sort.by("code"), 200)); }

    public Map<String, Object> saveCoupon(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String type = oneOf(b, "type", Set.of("PERCENT", "FIXED"), null); BigDecimal v = num(b.get("value"), "Value", 2, false, true); if (type.equals("PERCENT") && v.compareTo(new BigDecimal("100")) > 0) throw OpsException.invalid("INVALID_VALUE", "At most 100%.");
        Document x = new Document("code", text(b, "code", 30, true).toUpperCase(Locale.ROOT)).append("type", type).append("value", dec(v)).append("cycles", b.get("cycles") == null || str(b.get("cycles")).isEmpty() ? null : num(b.get("cycles"), "Cycles", 0, false, true).intValue()).append("maxRedemptions", b.get("maxRedemptions") == null || str(b.get("maxRedemptions")).isEmpty() ? null : num(b.get("maxRedemptions"), "Max uses", 0, false, true).intValue()).append("redeemed", 0).append("active", true);
        try { store.insert(c, COUPONS, x); } catch (DuplicateKeyException e) { throw OpsException.conflict("CODE_EXISTS", "That coupon code exists."); } return OpsStore.view(x);
    }
    public List<Map<String, Object>> coupons(OpsContext.Ctx c) { return OpsStore.views(store.list(c, COUPONS, null, Sort.by("code"), 200)); }

    /** Days after the due date at which a failed invoice is retried. After the last one the subscription is cancelled. */
    public Map<String, Object> setDunning(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); List<Integer> days = new ArrayList<>(); int prev = 0;
        for (Object o : (b.get("retryDays") instanceof List<?> l ? l : List.of())) { int x = num(o, "Day", 0, false, true).intValue(); if (x <= prev || x > 90) throw OpsException.invalid("INVALID_DAYS", "Days must increase and be at most 90."); days.add(x); prev = x; }
        if (days.isEmpty()) throw OpsException.invalid("DAYS_REQUIRED", "Give at least one retry day.");
        store.mongo().upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("retryDays", days).set("organizationId", c.org()), CFG); return Map.of("retryDays", days);
    }
    private List<Integer> retryDays(OpsContext.Ctx c) { Document x = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, CFG); List<Integer> r = new ArrayList<>(); if (x != null && x.get("retryDays") instanceof List<?> rl) for (Object o : rl) r.add(((Number) o).intValue()); return r.isEmpty() ? List.of(3, 5, 7) : r; }

    // ───────────── pricing ─────────────
    static BigDecimal price(Document plan, int qty, Map<String, Integer> addons) {
        BigDecimal base = switch (plan.getString("model")) {
            case "PER_USER" -> bd(plan.get("price")).multiply(BigDecimal.valueOf(qty));
            case "TIERED" -> { BigDecimal t = BigDecimal.ZERO; int left = qty; BigDecimal from = BigDecimal.ZERO; for (Document tr : docs(plan.get("tiers"))) { BigDecimal up = tr.get("upTo") == null ? null : bd(tr.get("upTo")); BigDecimal cap = up == null ? BigDecimal.valueOf(left) : up.subtract(from).min(BigDecimal.valueOf(left)); if (cap.signum() > 0) { t = t.add(cap.multiply(bd(tr.get("unitPrice")))); left -= cap.intValue(); } if (up != null) from = up; if (left <= 0) break; } yield t; }
            case "VOLUME" -> { BigDecimal unit = BigDecimal.ZERO; for (Document tr : docs(plan.get("tiers"))) { unit = bd(tr.get("unitPrice")); if (tr.get("upTo") == null || BigDecimal.valueOf(qty).compareTo(bd(tr.get("upTo"))) <= 0) break; } yield unit.multiply(BigDecimal.valueOf(qty)); }
            default -> bd(plan.get("price"));
        };
        for (Document a : docs(plan.get("addons"))) { Integer n = addons.get(a.getString("code")); if (n != null && n > 0) base = base.add(bd(a.get("price")).multiply(BigDecimal.valueOf(n))); }
        return m2(base);
    }
    private BigDecimal subPrice(OpsContext.Ctx c, Document sub) { Document p = store.get(c, PLANS, sub.getString("planId"), "plan"); return price(p, sub.getInteger("quantity", 1), addonMap(sub)); }
    private static Map<String, Integer> addonMap(Document sub) { Map<String, Integer> m = new HashMap<>(); Object a = sub.get("addons"); if (a instanceof Document dd) for (String k : dd.keySet()) m.put(k, ((Number) dd.get(k)).intValue()); return m; }
    private BigDecimal monthly(OpsContext.Ctx c, Document sub) { Document p = store.get(c, PLANS, sub.getString("planId"), "plan"); BigDecimal x = subPrice(c, sub); return "YEAR".equals(p.getString("interval")) ? x.divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP) : x; }

    private void event(OpsContext.Ctx c, Document sub, String type, BigDecimal delta) {
        store.insert(c, EVENTS, new Document("subId", sub.getString("_id")).append("customer", sub.getString("customerEmail")).append("type", type).append("delta", dec(delta)).append("on", LocalDate.now().toString()));
    }
    private Document sub(OpsContext.Ctx c, String id) { return store.get(c, SUBS, id, "subscription"); }

    // ───────────── subscriptions ─────────────
    public Map<String, Object> create(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document plan = store.get(c, PLANS, text(b, "planId", 80, true), "plan"); if (!Boolean.TRUE.equals(plan.getBoolean("active"))) throw OpsException.conflict("PLAN_OFF", "That plan isn't open for new subscriptions.");
        int qty = Optional.ofNullable(num(b.get("quantity"), "Quantity", 0, false, false)).orElse(BigDecimal.ONE).intValue();
        Document addons = new Document(); for (Map<String, Object> a : maps(b.get("addons"))) { String code = str(a.get("code")).toUpperCase(Locale.ROOT); if (docs(plan.get("addons")).stream().noneMatch(x -> x.getString("code").equals(code))) throw OpsException.invalid("UNKNOWN_ADDON", code + " isn't an add-on of this plan."); addons.put(code, num(a.get("quantity"), "Add-on quantity", 0, false, true).intValue()); }
        LocalDate start = b.get("startsOn") == null ? LocalDate.now() : date(b.get("startsOn"), "Start", true);
        Document s = new Document("number", "SUB-" + String.format("%05d", store.next(c, "sub"))).append("customerName", text(b, "customerName", 100, true)).append("customerEmail", text(b, "customerEmail", 160, true).toLowerCase(Locale.ROOT)).append("planId", plan.getString("_id")).append("quantity", qty).append("addons", addons).append("startedOn", start.toString()).append("cancelAtPeriodEnd", false).append("credit", dec(BigDecimal.ZERO));
        int trial = plan.getInteger("trialDays", 0);
        if (trial > 0) { s.append("status", "TRIAL").append("trialEnd", start.plusDays(trial).toString()).append("currentPeriodStart", start.toString()).append("currentPeriodEnd", start.plusDays(trial).toString()); }
        else s.append("status", "ACTIVE").append("currentPeriodStart", start.toString()).append("currentPeriodEnd", plus(start, plan.getString("interval")).toString());
        if (b.get("coupon") != null && !str(b.get("coupon")).isBlank()) applyCoupon(c, s, str(b.get("coupon")));
        store.insert(c, SUBS, s);
        if (trial == 0) { invoiceFor(c, s, plan, start, plus(start, plan.getString("interval")), "RECURRING"); event(c, s, "NEW", monthly(c, s)); }
        return OpsStore.view(s);
    }

    private void applyCoupon(OpsContext.Ctx c, Document s, String code) {
        Document cp = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(code.trim().toUpperCase(Locale.ROOT)).and("active").is(true)), Document.class, COUPONS);
        if (cp == null) throw OpsException.invalid("INVALID_COUPON", "That coupon isn't valid.");
        Criteria cr = Criteria.where("_id").is(cp.getString("_id")); if (cp.get("maxRedemptions") != null) cr = cr.and("redeemed").lt(cp.getInteger("maxRedemptions"));
        if (store.mongo().updateFirst(Query.query(cr), new Update().inc("redeemed", 1), COUPONS).getModifiedCount() != 1) throw OpsException.conflict("COUPON_USED_UP", "That coupon has been used up.");
        s.put("couponCode", cp.getString("code")); s.put("couponType", cp.getString("type")); s.put("couponValue", cp.get("value")); s.put("couponCyclesLeft", cp.get("cycles"));
    }

    /** One invoice per subscription, period and kind. Running it twice does nothing. */
    private Document invoiceFor(OpsContext.Ctx c, Document s, Document plan, LocalDate from, LocalDate to, String kind) {
        BigDecimal sub = subPrice(c, s); List<Document> lines = new ArrayList<>(); lines.add(new Document("description", plan.getString("name") + " " + from + " to " + to).append("amount", dec(sub)));
        if ("METERED".equals(plan.getString("model"))) { /* usage for the period just ended is billed in arrears; the first period has none */ }
        BigDecimal disc = BigDecimal.ZERO; String cType = s.getString("couponType");
        if (cType != null && (s.get("couponCyclesLeft") == null || s.getInteger("couponCyclesLeft", 0) > 0)) { disc = "PERCENT".equals(cType) ? sub.multiply(bd(s.get("couponValue"))).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP) : bd(s.get("couponValue")).min(sub); if (disc.signum() > 0) { lines.add(new Document("description", "Coupon " + s.getString("couponCode")).append("amount", dec(disc.negate()))); if (s.get("couponCyclesLeft") != null) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(s.getString("_id"))), new Update().inc("couponCyclesLeft", -1), SUBS); } }
        BigDecimal usage = BigDecimal.ZERO;
        if ("METERED".equals(plan.getString("model")) && "RECURRING".equals(kind)) { LocalDate ps = from.minusDays(ChronoUnit.DAYS.between(from, to)); usage = usageCharge(c, s, plan, s.getString("lastBilledFrom") == null ? ps : d(s.getString("lastBilledFrom")), from); if (usage.signum() > 0) lines.add(new Document("description", "Usage").append("amount", dec(usage))); }
        BigDecimal total = sub.subtract(disc).add(usage), credit = bd(s.get("credit")), used = credit.min(total.max(BigDecimal.ZERO));
        if (used.signum() > 0) { lines.add(new Document("description", "Credit applied").append("amount", dec(used.negate()))); total = total.subtract(used); store.mongo().updateFirst(Query.query(Criteria.where("_id").is(s.getString("_id"))), new Update().set("credit", dec(credit.subtract(used))), SUBS); }
        Document inv = new Document("_id", c.org() + ":" + s.getString("_id") + ":" + from + ":" + kind).append("organizationId", c.org()).append("createdAt", new Date()).append("createdBy", c.email()).append("number", "INV-" + String.format("%05d", store.next(c, "sbinv"))).append("subId", s.getString("_id")).append("subNumber", s.getString("number")).append("customerName", s.getString("customerName")).append("customerEmail", s.getString("customerEmail"))
                .append("kind", kind).append("periodStart", from.toString()).append("periodEnd", to.toString()).append("dueOn", from.toString()).append("lines", lines).append("total", dec(m2(total))).append("paid", dec(BigDecimal.ZERO)).append("status", total.signum() == 0 ? "PAID" : "OPEN").append("attempts", new ArrayList<Document>()).append("currency", plan.getString("currency"));
        try { store.mongo().insert(inv, INV); } catch (DuplicateKeyException e) { return store.mongo().findOne(Query.query(Criteria.where("_id").is(inv.getString("_id"))), Document.class, INV); }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(s.getString("_id"))), new Update().set("lastBilledFrom", from.toString()), SUBS);
        return inv;
    }

    private BigDecimal usageCharge(OpsContext.Ctx c, Document s, Document plan, LocalDate from, LocalDate to) {
        BigDecimal qty = BigDecimal.ZERO; for (Document u : store.list(c, USAGE, Criteria.where("subId").is(s.getString("_id")).and("on").gte(from.toString()).lt(to.toString()), null, 5000)) qty = qty.add(bd(u.get("quantity")));
        return m2(qty.subtract(bd(plan.get("includedUnits"))).max(BigDecimal.ZERO).multiply(bd(plan.get("unitPrice"))));
    }

    /** Usage is recorded with a key you choose, so sending the same record twice counts once. */
    public Map<String, Object> recordUsage(OpsContext.Ctx c, String subId, Map<String, Object> b) {
        Document s = sub(c, subId); Document p = store.get(c, PLANS, s.getString("planId"), "plan"); if (!"METERED".equals(p.getString("model"))) throw OpsException.conflict("NOT_METERED", "That plan isn't metered.");
        if (!Set.of("ACTIVE", "TRIAL", "PAST_DUE").contains(s.getString("status"))) throw OpsException.conflict("NOT_ACTIVE", "The subscription isn't running.");
        String key = text(b, "key", 80, true); BigDecimal q = num(b.get("quantity"), "Quantity", 3, false, true); LocalDate on = b.get("on") == null ? LocalDate.now() : date(b.get("on"), "Date", true);
        Document u = new Document("_id", c.org() + ":" + subId + ":" + key).append("organizationId", c.org()).append("subId", subId).append("quantity", dec(q)).append("on", on.toString()).append("createdAt", new Date()).append("by", c.email());
        try { store.mongo().insert(u, USAGE); } catch (DuplicateKeyException e) { return Map.of("duplicate", true); }
        return Map.of("recorded", true);
    }

    public List<Map<String, Object>> subs(OpsContext.Ctx c, String status) {
        List<Map<String, Object>> out = new ArrayList<>(); for (Document s : store.list(c, SUBS, status == null || status.isBlank() ? null : Criteria.where("status").is(status.toUpperCase(Locale.ROOT)), Sort.by(Sort.Direction.DESC, "createdAt"), 1000)) { Map<String, Object> v = OpsStore.view(s); try { v.put("periodPrice", subPrice(c, s)); } catch (RuntimeException ignored) { /* plan removed */ } out.add(v); } return out;
    }

    /** Upgrade or downgrade now. The unused part of the old price is credited and the rest of the period is charged at the new price. */
    public Map<String, Object> change(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document s = sub(c, id);
        if (!"ACTIVE".equals(s.getString("status"))) throw OpsException.conflict("NOT_ACTIVE", "Only an active subscription can be changed.");
        Document oldPlan = store.get(c, PLANS, s.getString("planId"), "plan"), newPlan = b.get("planId") == null ? oldPlan : store.get(c, PLANS, str(b.get("planId")), "plan");
        if (!oldPlan.getString("interval").equals(newPlan.getString("interval")) || !oldPlan.getString("currency").equals(newPlan.getString("currency"))) throw OpsException.invalid("INTERVAL_MISMATCH", "Switching between monthly and yearly or between currencies is done with the Switch action (POST .../switch), which credits the unused paid part and starts the new plan today.");
        BigDecimal oldMonthly = monthly(c, s), oldPrice = subPrice(c, s);
        s.put("planId", newPlan.getString("_id")); if (b.get("quantity") != null) s.put("quantity", num(b.get("quantity"), "Quantity", 0, false, true).intValue());
        if (b.get("addons") != null) { Document ad = new Document(); for (Map<String, Object> a : maps(b.get("addons"))) ad.put(str(a.get("code")).toUpperCase(Locale.ROOT), num(a.get("quantity"), "Add-on quantity", 0, false, true).intValue()); s.put("addons", ad); }
        BigDecimal newPrice = subPrice(c, s), newMonthly = monthly(c, s);
        LocalDate ps = d(s.getString("currentPeriodStart")), pe = d(s.getString("currentPeriodEnd")), today = LocalDate.now(); long total = ChronoUnit.DAYS.between(ps, pe), left = Math.max(0, Math.min(total, ChronoUnit.DAYS.between(today, pe)));
        BigDecimal diff = newPrice.subtract(oldPrice).multiply(BigDecimal.valueOf(left)).divide(BigDecimal.valueOf(Math.max(1, total)), 2, RoundingMode.HALF_UP);
        store.save(SUBS, s);
        if (diff.signum() > 0) { Document inv = new Document("_id", c.org() + ":" + id + ":" + today + ":PRORATION:" + store.next(c, "prorate")).append("organizationId", c.org()).append("createdAt", new Date()).append("createdBy", c.email()).append("number", "INV-" + String.format("%05d", store.next(c, "sbinv"))).append("subId", id).append("subNumber", s.getString("number")).append("customerName", s.getString("customerName")).append("customerEmail", s.getString("customerEmail")).append("kind", "PRORATION").append("periodStart", today.toString()).append("periodEnd", pe.toString()).append("dueOn", today.toString()).append("lines", new ArrayList<>(List.of(new Document("description", "Change of plan, " + left + " of " + total + " days").append("amount", dec(diff))))).append("total", dec(diff)).append("paid", dec(BigDecimal.ZERO)).append("status", "OPEN").append("attempts", new ArrayList<Document>()).append("currency", newPlan.getString("currency")); store.mongo().insert(inv, INV); }
        else if (diff.signum() < 0) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("credit", dec(bd(s.get("credit")).add(diff.negate()))), SUBS);
        BigDecimal delta = newMonthly.subtract(oldMonthly); if (delta.signum() != 0) event(c, s, delta.signum() > 0 ? "EXPANSION" : "CONTRACTION", delta);
        store.audit(c, "subscriptions", "subscription", id, "CHANGED", "proration " + diff); return OpsStore.view(sub(c, id));
    }

    /**
     * Move a running subscription to a plan with a different interval (monthly/yearly) or currency. The unused, already paid part of the current period becomes credit,
     * the new plan starts today and is billed at once (credit is applied). A different currency needs an exchange rate that you state; it is applied to the credit and recorded.
     * Not offered for metered plans (their usage would be lost) and not while a coupon with limited cycles is running on an unpaid period.
     */
    public Map<String, Object> switchTerms(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document s = sub(c, id);
        if (!"ACTIVE".equals(s.getString("status"))) throw OpsException.conflict("NOT_ACTIVE", "Only an active subscription can be switched.");
        Document oldPlan = store.get(c, PLANS, s.getString("planId"), "plan"), newPlan = store.get(c, PLANS, text(b, "planId", 80, true), "plan");
        if (!Boolean.TRUE.equals(newPlan.getBoolean("active"))) throw OpsException.conflict("PLAN_OFF", "That plan isn't open for new subscriptions.");
        boolean curChange = !oldPlan.getString("currency").equals(newPlan.getString("currency")), intChange = !oldPlan.getString("interval").equals(newPlan.getString("interval"));
        if (!curChange && !intChange) throw OpsException.invalid("NOTHING_TO_SWITCH", "That plan has the same interval and currency. Use the normal change instead.");
        if ("METERED".equals(oldPlan.getString("model")) || "METERED".equals(newPlan.getString("model"))) throw OpsException.conflict("METERED_SWITCH", "Metered plans can't be switched here: unbilled usage would be lost.");
        BigDecimal rate = BigDecimal.ONE;
        if (curChange) { rate = num(b.get("exchangeRate"), "Exchange rate", 6, false, true); if (rate.signum() <= 0) throw OpsException.invalid("RATE_REQUIRED", "Give the exchange rate from " + oldPlan.getString("currency") + " to " + newPlan.getString("currency") + "."); }
        LocalDate ps = d(s.getString("currentPeriodStart")), pe = d(s.getString("currentPeriodEnd")), today = LocalDate.now();
        long total = Math.max(1, ChronoUnit.DAYS.between(ps, pe)), left = Math.max(0, Math.min(total, ChronoUnit.DAYS.between(today, pe)));
        BigDecimal paidCur = BigDecimal.ZERO;
        for (Document ci : store.list(c, INV, Criteria.where("subId").is(id).and("periodStart").is(ps.toString()).and("status").in("OPEN", "PAID"), null, 20)) {
            paidCur = paidCur.add(bd(ci.get("paid"))); for (Document ln : docs(ci.get("lines"))) if ("Credit applied".equals(ln.getString("description"))) paidCur = paidCur.add(bd(ln.get("amount")).negate());
        }
        BigDecimal unused = m2(subPrice(c, s).multiply(BigDecimal.valueOf(left)).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)).min(paidCur);
        BigDecimal creditOld = bd(s.get("credit")).add(unused), creditNew = m2(creditOld.multiply(rate));
        BigDecimal oldMonthly = monthly(c, s);
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("ACTIVE").and("currentPeriodEnd").is(pe.toString())),
                new Update().set("planId", newPlan.getString("_id")).set("credit", dec(creditNew)).set("currentPeriodStart", today.toString()).set("currentPeriodEnd", plus(today, newPlan.getString("interval")).toString()), SUBS).getModifiedCount() != 1)
            throw OpsException.conflict("CHANGED_MEANWHILE", "The subscription changed while switching. Reload and try again.");
        s = sub(c, id);
        Document inv = invoiceFor(c, s, newPlan, today, plus(today, newPlan.getString("interval")), "SWITCH");
        BigDecimal newMonthly = monthly(c, s);
        if (!curChange && newMonthly.subtract(oldMonthly).signum() != 0) event(c, s, newMonthly.compareTo(oldMonthly) > 0 ? "EXPANSION" : "CONTRACTION", newMonthly.subtract(oldMonthly));
        store.audit(c, "subscriptions", "subscription", id, "SWITCHED", oldPlan.getString("interval") + " " + oldPlan.getString("currency") + " to " + newPlan.getString("interval") + " " + newPlan.getString("currency") + "; credit " + creditOld + " -> " + creditNew + (curChange ? " at rate " + rate.toPlainString() : ""));
        Map<String, Object> out = new LinkedHashMap<>(OpsStore.view(sub(c, id))); out.put("switchInvoice", OpsStore.view(inv)); out.put("creditCarried", creditNew); return out;
    }

    public Map<String, Object> pause(OpsContext.Ctx c, String id) { c.requireManager(); Document s = sub(c, id); BigDecimal m = monthly(c, s); if (!store.claim(c, SUBS, id, List.of("ACTIVE"), new Update().set("status", "PAUSED").set("pausedOn", LocalDate.now().toString()))) throw OpsException.conflict("NOT_ACTIVE", "Only an active subscription can be paused."); event(c, s, "CONTRACTION", m.negate()); return OpsStore.view(sub(c, id)); }
    /** Resuming starts a fresh billing period today and bills it. */
    public Map<String, Object> resume(OpsContext.Ctx c, String id) {
        c.requireManager(); Document s = sub(c, id); Document plan = store.get(c, PLANS, s.getString("planId"), "plan"); LocalDate t = LocalDate.now();
        if (!store.claim(c, SUBS, id, List.of("PAUSED"), new Update().set("status", "ACTIVE").set("currentPeriodStart", t.toString()).set("currentPeriodEnd", plus(t, plan.getString("interval")).toString()).unset("pausedOn"))) throw OpsException.conflict("NOT_PAUSED", "It isn't paused.");
        s = sub(c, id); invoiceFor(c, s, plan, t, plus(t, plan.getString("interval")), "RECURRING"); event(c, s, "EXPANSION", monthly(c, s)); return OpsStore.view(s);
    }
    public Map<String, Object> cancel(OpsContext.Ctx c, String id, boolean atPeriodEnd, String reason) {
        c.requireManager(); if (reason == null || reason.trim().length() < 3) throw OpsException.invalid("REASON_REQUIRED", "Give a reason.");
        Document s = sub(c, id);
        if (atPeriodEnd) { if (!store.claim(c, SUBS, id, List.of("ACTIVE", "TRIAL"), new Update().set("cancelAtPeriodEnd", true).set("cancelReason", reason.trim()))) throw OpsException.conflict("NOT_ACTIVE", "It isn't running."); }
        else { BigDecimal m = Set.of("ACTIVE", "PAST_DUE").contains(s.getString("status")) ? monthly(c, s) : BigDecimal.ZERO; if (!store.claim(c, SUBS, id, List.of("ACTIVE", "TRIAL", "PAUSED", "PAST_DUE"), new Update().set("status", "CANCELLED").set("cancelledOn", LocalDate.now().toString()).set("cancelReason", reason.trim()))) throw OpsException.conflict("ALREADY_CLOSED", "Already cancelled."); if (m.signum() > 0) event(c, s, "CHURN", m.negate()); }
        store.audit(c, "subscriptions", "subscription", id, atPeriodEnd ? "CANCEL_AT_END" : "CANCELLED", reason); return OpsStore.view(sub(c, id));
    }

    /** Renewals: ends trials, bills the next period of every running subscription whose period is over, closes ones set to cancel. Safe to run any number of times. */
    public Map<String, Object> runBilling(OpsContext.Ctx c, String asOfText) {
        c.requireManager(); LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : date(asOfText, "Date", true); int renewed = 0, trialsEnded = 0, closed = 0;
        for (Document s : store.list(c, SUBS, Criteria.where("status").in("ACTIVE", "TRIAL", "PAST_DUE"), null, 5000)) {
            int guard = 0;
            while (guard++ < 24) {
                LocalDate end = d(s.getString("currentPeriodEnd")); if (end.isAfter(asOf)) break;
                Document plan = store.get(c, PLANS, s.getString("planId"), "plan");
                if (s.getBoolean("cancelAtPeriodEnd", false)) { BigDecimal m = "ACTIVE".equals(s.getString("status")) ? monthly(c, s) : BigDecimal.ZERO; if (store.claim(c, SUBS, s.getString("_id"), List.of("ACTIVE", "TRIAL", "PAST_DUE"), new Update().set("status", "CANCELLED").set("cancelledOn", end.toString()))) { closed++; if (m.signum() > 0) event(c, s, "CHURN", m.negate()); } break; }
                boolean wasTrial = "TRIAL".equals(s.getString("status")); LocalDate next = plus(end, plan.getString("interval"));
                boolean moved = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(s.getString("_id")).and("currentPeriodEnd").is(end.toString())), new Update().set("currentPeriodStart", end.toString()).set("currentPeriodEnd", next.toString()).set("status", wasTrial ? "ACTIVE" : s.getString("status")), SUBS).getModifiedCount() == 1;
                if (!moved) break;
                invoiceFor(c, s, plan, end, next, "RECURRING"); s.put("currentPeriodStart", end.toString()); s.put("currentPeriodEnd", next.toString()); if (wasTrial) { s.put("status", "ACTIVE"); trialsEnded++; event(c, s, "NEW", monthly(c, s)); } else renewed++;
            }
        }
        return Map.of("renewed", renewed, "trialsEnded", trialsEnded, "cancelled", closed);
    }

    // ───────────── invoices, payments, dunning ─────────────
    public List<Map<String, Object>> invoices(OpsContext.Ctx c, String status, String subId) {
        Criteria cr = null; if (status != null && !status.isBlank()) cr = Criteria.where("status").is(status.toUpperCase(Locale.ROOT)); if (subId != null && !subId.isBlank()) cr = cr == null ? Criteria.where("subId").is(subId) : cr.and("subId").is(subId);
        return OpsStore.views(store.list(c, INV, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 1000));
    }
    public Map<String, Object> pay(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document i = store.get(c, INV, id, "invoice"); BigDecimal amt = num(b.get("amount"), "Amount", 2, false, true); String ref = text(b, "reference", 80, true);
        BigDecimal owed = bd(i.get("total")).subtract(bd(i.get("paid"))); if (amt.compareTo(owed) > 0) throw OpsException.conflict("OVERPAYMENT", "That is more than the " + owed + " owed.");
        boolean full = amt.compareTo(owed) == 0;
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("OPEN").and("paid").is(i.get("paid"))), new Update().set("paid", dec(bd(i.get("paid")).add(amt))).set("status", full ? "PAID" : "OPEN").push("payments", new Document("amount", dec(amt)).append("reference", ref).append("by", c.email()).append("at", new Date())), INV).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "The invoice changed. Reload and try again.");
        if (full) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(i.getString("subId")).and("status").is("PAST_DUE")), new Update().set("status", "ACTIVE"), SUBS);
        return OpsStore.view(store.get(c, INV, id, "invoice"));
    }
    public Map<String, Object> voidInvoice(OpsContext.Ctx c, String id, String reason) { c.requireManager(); if (reason == null || reason.trim().length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Give a reason."); Document i = store.get(c, INV, id, "invoice"); if (bd(i.get("paid")).signum() > 0) throw OpsException.conflict("HAS_PAYMENTS", "It has payments."); String linked = i.getString("accountingInvoiceId"); if (linked != null && (("PENDING".equals(linked)) || SubsBilling.draftExists(c.org(), linked, store.mongo()))) throw OpsException.conflict("SENT_TO_ACCOUNTING", "This invoice was sent to Accounting. Discard or void it there first, then void it here."); if (!store.claim(c, INV, id, List.of("OPEN"), new Update().set("status", "VOID").set("voidReason", reason.trim()))) throw OpsException.conflict("NOT_OPEN", "Only an open invoice can be voided."); return OpsStore.view(store.get(c, INV, id, "invoice")); }

    /** A person records that a retry of the payment failed. */
    public Map<String, Object> failAttempt(OpsContext.Ctx c, String id, String reason) {
        c.requireManager(); Document i = store.get(c, INV, id, "invoice"); if (!"OPEN".equals(i.getString("status"))) throw OpsException.conflict("NOT_OPEN", "It isn't open.");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().push("attempts", new Document("at", new Date()).append("by", c.email()).append("reason", reason == null ? "" : reason)), INV);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(i.getString("subId")).and("status").is("ACTIVE")), new Update().set("status", "PAST_DUE"), SUBS);
        return OpsStore.view(store.get(c, INV, id, "invoice"));
    }
    /** What dunning requires today: the next retry for each unpaid invoice, and invoices past the last retry day (these cancel the subscription when you apply). */
    public List<Map<String, Object>> dunning(OpsContext.Ctx c, String asOfText, boolean apply) {
        LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : date(asOfText, "Date", true); List<Integer> days = retryDays(c); List<Map<String, Object>> out = new ArrayList<>();
        for (Document i : store.list(c, INV, Criteria.where("status").is("OPEN").and("total").gt(org.bson.types.Decimal128.parse("0")), null, 2000)) {
            long late = ChronoUnit.DAYS.between(d(i.getString("dueOn")), asOf); if (late < 0) continue; int attempts = docs(i.get("attempts")).size();
            String action; if (late > days.get(days.size() - 1) && attempts >= days.size()) { action = "CANCEL_SUBSCRIPTION"; if (apply && c.manager()) { store.claim(c, INV, i.getString("_id"), List.of("OPEN"), new Update().set("status", "UNCOLLECTIBLE")); store.claim(c, SUBS, i.getString("subId"), List.of("ACTIVE", "PAST_DUE"), new Update().set("status", "CANCELLED").set("cancelledOn", asOf.toString()).set("cancelReason", "Unpaid invoice " + i.getString("number"))); } }
            else if (attempts < days.size() && late >= days.get(attempts)) action = "RETRY_PAYMENT"; else if (late == 0) action = "REMIND"; else continue;
            out.add(Map.of("invoiceId", i.getString("_id"), "number", i.getString("number"), "customer", i.getString("customerName"), "daysLate", late, "attempts", attempts, "action", action, "applied", apply && action.equals("CANCEL_SUBSCRIPTION")));
        }
        return out;
    }

    // ───────────── revenue recognition and reports ─────────────
    /** Straight line by day over each paid or part-paid invoice's period. Shown only; nothing is posted. */
    public Map<String, Object> revenue(OpsContext.Ctx c, String asOfText) {
        LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : date(asOfText, "Date", true); BigDecimal rec = BigDecimal.ZERO, def = BigDecimal.ZERO; List<Map<String, Object>> rows = new ArrayList<>();
        for (Document i : store.list(c, INV, Criteria.where("status").in("PAID", "OPEN"), null, 5000)) {
            BigDecimal paid = bd(i.get("paid")); if (paid.signum() <= 0) continue; LocalDate ps = d(i.getString("periodStart")), pe = d(i.getString("periodEnd")); long tot = Math.max(1, ChronoUnit.DAYS.between(ps, pe)), el = Math.max(0, Math.min(tot, ChronoUnit.DAYS.between(ps, asOf)));
            BigDecimal r = paid.multiply(BigDecimal.valueOf(el)).divide(BigDecimal.valueOf(tot), 2, RoundingMode.HALF_UP); rec = rec.add(r); def = def.add(paid.subtract(r));
            if (el < tot) rows.add(Map.of("invoice", i.getString("number"), "customer", i.getString("customerName"), "recognised", r, "deferred", m2(paid.subtract(r)), "endsOn", pe.toString()));
        }
        return Map.of("asOf", asOf.toString(), "recognised", m2(rec), "deferred", m2(def), "open", rows, "note", "Shown only. Nothing is posted to accounting.");
    }

    public Map<String, Object> report(OpsContext.Ctx c) {
        BigDecimal mrr = BigDecimal.ZERO; int active = 0, trial = 0, paused = 0, pastDue = 0, cancelled = 0; Set<String> customers = new HashSet<>();
        for (Document s : store.list(c, SUBS, null, null, 5000)) { switch (s.getString("status")) { case "ACTIVE" -> { active++; mrr = mrr.add(monthly(c, s)); customers.add(s.getString("customerEmail")); } case "PAST_DUE" -> { pastDue++; mrr = mrr.add(monthly(c, s)); customers.add(s.getString("customerEmail")); } case "TRIAL" -> trial++; case "PAUSED" -> paused++; default -> cancelled++; } }
        LocalDate from = LocalDate.now().minusDays(30); BigDecimal nw = BigDecimal.ZERO, exp = BigDecimal.ZERO, con = BigDecimal.ZERO, churn = BigDecimal.ZERO; Set<String> churned = new HashSet<>();
        for (Document e : store.list(c, EVENTS, Criteria.where("on").gte(from.toString()), null, 5000)) { BigDecimal dl = bd(e.get("delta")); switch (e.getString("type")) { case "NEW" -> nw = nw.add(dl); case "EXPANSION" -> exp = exp.add(dl); case "CONTRACTION" -> con = con.add(dl.abs()); case "CHURN" -> { churn = churn.add(dl.abs()); churned.add(e.getString("customer")); } default -> { } } }
        BigDecimal opening = mrr.subtract(nw).subtract(exp).add(con).add(churn); Map<String, Object> out = new LinkedHashMap<>();
        out.put("mrr", m2(mrr)); out.put("arr", m2(mrr.multiply(new BigDecimal("12")))); out.put("activeSubscriptions", active); out.put("trials", trial); out.put("paused", paused); out.put("pastDue", pastDue); out.put("cancelled", cancelled);
        out.put("last30Days", Map.of("newMrr", m2(nw), "expansionMrr", m2(exp), "contractionMrr", m2(con), "churnedMrr", m2(churn)));
        out.put("revenueChurnPercent", opening.signum() > 0 ? churn.multiply(new BigDecimal("100")).divide(opening, 2, RoundingMode.HALF_UP) : null);
        out.put("netRevenueRetentionPercent", opening.signum() > 0 ? opening.add(exp).subtract(con).subtract(churn).multiply(new BigDecimal("100")).divide(opening, 2, RoundingMode.HALF_UP) : null);
        BigDecimal arpa = customers.isEmpty() ? null : mrr.divide(BigDecimal.valueOf(customers.size()), 2, RoundingMode.HALF_UP); int startCust = Math.max(1, customers.size() + churned.size());
        BigDecimal custChurn = BigDecimal.valueOf(churned.size()).divide(BigDecimal.valueOf(startCust), 6, RoundingMode.HALF_UP);
        out.put("averageRevenuePerCustomer", arpa); out.put("lifetimeValue", arpa != null && custChurn.signum() > 0 ? m2(arpa.divide(custChurn, 2, RoundingMode.HALF_UP)) : null);
        out.put("note", "Lifetime value is average monthly revenue per customer divided by the last 30 days' customer churn rate; it is not shown when nobody churned. Based on recorded changes since this module was first used.");
        return out;
    }
}
