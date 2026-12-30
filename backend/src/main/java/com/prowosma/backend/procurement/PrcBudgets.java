package com.prowosma.backend.procurement;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.core.AccRole;
import com.prowosma.backend.inventory.InvItem;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * PRC-001 budgets. A budget line is an amount for a span of months, optionally limited by department, cost centre, project, item category and item; a purchase order is measured against every line that matches it.
 * Approving an order RESERVES its value on each matching line (one guarded write, so two simultaneous approvals can't both fit), cancelling releases it, receiving goods (or, by setting, billing them) CONSUMES it,
 * and closing an order short releases what was never received. Every step is one ledger entry under a fixed key, so repeating a step does nothing twice. Over budget is refused unless a finance approver gives a reason.
 * With no budget line matching, nothing is checked: workspaces that never set one see no change. Budget lines in the order's currency only; a line in another currency never matches.
 * This is separate from the older company-wide check on requisitions (which reads the published plan); approved requisitions count there, not here, so nothing is counted twice.
 */
@Service
public class PrcBudgets {
    static final String LINES = "prc_budget_lines", LEDGER = "prc_budget_ledger", SETTINGS = "prc_budget_settings";
    private final MongoTemplate mongo;
    private final OpsStore store;
    private final AccContext accCtx;

    public PrcBudgets(MongoTemplate mongo, OpsStore store, AccContext accCtx) { this.mongo = mongo; this.store = store; this.accCtx = accCtx; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }
    private static org.bson.types.Decimal128 dec(BigDecimal v) { return new org.bson.types.Decimal128(v); }

    /** Someone with an accounting role that can post (an accountant or an accounting admin, which includes workspace owners and admins). */
    boolean isFinance(OpsContext.Ctx c) {
        try { AccRole r = accCtx.of(c.email()).role(); return r == AccRole.ACC_ADMIN || r == AccRole.ACCOUNTANT; } catch (RuntimeException e) { return false; }
    }

    // ───────────── settings ─────────────
    public String consumeOn(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        return d == null || d.getString("consumeOn") == null ? "RECEIPT" : d.getString("consumeOn");
    }

    public Map<String, Object> saveSettings(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String on = str(b.get("consumeOn")).toUpperCase(Locale.ROOT);
        if (!on.equals("RECEIPT") && !on.equals("INVOICE")) throw OpsException.invalid("INVALID_POLICY", "Budget is used up at RECEIPT of goods or when the supplier INVOICE is booked.");
        if (!on.equals(consumeOn(c)) && mongo.exists(Query.query(org(c).and("type").is("RESERVE")), LEDGER)) throw OpsException.conflict("POLICY_LOCKED", "Orders already hold budget under the current policy. Change it only while none do.");
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("organizationId", c.org()).set("consumeOn", on), SETTINGS);
        store.audit(c, "procurement", "budget", c.org(), "POLICY", on);
        return Map.of("consumeOn", on);
    }

    // ───────────── budget lines ─────────────
    public Map<String, Object> addLine(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String name = OpsStore.text(b, "name", 100, true), from = str(b.get("fromMonth")), to = str(b.get("toMonth")), cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        try { java.time.YearMonth f = java.time.YearMonth.parse(from), t = java.time.YearMonth.parse(to); if (t.isBefore(f) || java.time.temporal.ChronoUnit.MONTHS.between(f, t) > 59) throw new IllegalArgumentException(); }
        catch (RuntimeException e) { throw OpsException.invalid("INVALID_PERIOD", "Give the first and last month (like 2026-04 and 2027-03), at most 60 months apart."); }
        if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code.");
        BigDecimal amount = OpsStore.num(b.get("amount"), "The amount", 2, false, true);
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("name", name).append("fromMonth", from).append("toMonth", to).append("currency", cur).append("amount", dec(amount))
                .append("committed", dec(BigDecimal.ZERO)).append("reserved", dec(BigDecimal.ZERO)).append("consumed", dec(BigDecimal.ZERO)).append("status", "ACTIVE").append("createdBy", c.email()).append("createdAt", new Date());
        for (String k : List.of("department", "costCentre", "project", "category", "itemId")) {
            String v = str(b.get(k));
            if (v.length() > 100) throw OpsException.invalid("INVALID_DIMENSION", "A " + k + " is at most 100 characters.");
            if (k.equals("itemId") && !v.isEmpty() && !mongo.exists(Query.query(org(c).and("_id").is(v)), InvItem.class)) throw OpsException.invalid("INVALID_ITEM", "That item isn't one of yours.");
            d.append(k, v.isEmpty() ? null : (k.equals("itemId") ? v : v.toLowerCase(Locale.ROOT)));
        }
        mongo.insert(d, LINES);
        store.audit(c, "procurement", "budget", d.getString("_id"), "LINE_ADDED", name);
        return view(d);
    }

    public Map<String, Object> voidLine(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, LINES, id, "budget line");
        if (bd(d.get("reserved")).signum() != 0) throw OpsException.conflict("IN_USE", "Open orders still hold this budget. Cancel or receive them first.");
        if (!store.claim(c, LINES, id, List.of("ACTIVE"), new Update().set("status", "VOID"))) throw OpsException.conflict("WRONG_STATE", "Already void.");
        store.audit(c, "procurement", "budget", id, "LINE_VOIDED", null);
        return view(store.get(c, LINES, id, "budget line"));
    }

    public List<Map<String, Object>> lines(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, LINES, null, Sort.by("fromMonth", "name"), 500)) out.add(view(d));
        return out;
    }

    private Map<String, Object> view(Document d) {
        Map<String, Object> m = new LinkedHashMap<>(OpsStore.view(d));
        for (String k : new String[]{"amount", "committed", "reserved", "consumed"}) m.put(k, bd(d.get(k)).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        m.put("remaining", bd(d.get("amount")).subtract(bd(d.get("committed"))).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        return m;
    }

    /** The ledger of one order (or of one budget line): every reserve, release and consume. */
    public List<Map<String, Object>> ledger(OpsContext.Ctx c, String orderId, String lineId) {
        Criteria cr = new Criteria(); if (orderId != null && !orderId.isBlank()) cr = Criteria.where("orderId").is(orderId); if (lineId != null && !lineId.isBlank()) cr = cr.and("lineId").is(lineId);
        return OpsStore.views(store.list(c, LEDGER, cr, Sort.by("at"), 500));
    }

    // ───────────── what an order needs ─────────────
    record Need(Document line, BigDecimal amount) {}

    private List<Need> needs(OpsContext.Ctx c, PrcOrder o) {
        String month = (o.getExpectedDate() != null && o.getExpectedDate().length() >= 7 ? o.getExpectedDate() : LocalDate.now().toString()).substring(0, 7);
        Map<String, InvItem> items = new HashMap<>();
        for (InvItem it : mongo.find(Query.query(org(c)), InvItem.class)) items.put(it.getId(), it);
        Map<String, String> dims = o.getDimensions() == null ? Map.of() : o.getDimensions();
        List<Need> out = new ArrayList<>();
        for (Document bl : mongo.find(Query.query(org(c).and("status").is("ACTIVE").and("currency").is(o.getCurrency()).and("fromMonth").lte(month).and("toMonth").gte(month)), Document.class, LINES)) {
            if (bl.getString("department") != null && !bl.getString("department").equals(dims.get("department"))) continue;
            if (bl.getString("costCentre") != null && !bl.getString("costCentre").equals(dims.get("costCentre"))) continue;
            if (bl.getString("project") != null && !bl.getString("project").equals(dims.get("project"))) continue;
            BigDecimal sum = BigDecimal.ZERO;
            for (PrcOrder.Line l : o.getLines()) {
                InvItem it = items.get(l.getItemId());
                if (bl.getString("itemId") != null && !bl.getString("itemId").equals(l.getItemId())) continue;
                if (bl.getString("category") != null && (it == null || it.getCategory() == null || !bl.getString("category").equalsIgnoreCase(it.getCategory().trim()))) continue;
                sum = sum.add(l.getQuantity().multiply(l.getUnitPrice()));
            }
            if (sum.signum() > 0) out.add(new Need(bl, sum.setScale(2, RoundingMode.HALF_UP)));
        }
        return out;
    }

    // ───────────── reserve / release / consume ─────────────
    private boolean entry(OpsContext.Ctx c, String key, String lineId, String orderId, String type, BigDecimal amount, String note, boolean override) {
        Document e = new Document("_id", key).append("organizationId", c.org()).append("lineId", lineId).append("orderId", orderId).append("type", type).append("amount", dec(amount)).append("by", c.email()).append("at", new Date()).append("override", override);
        if (note != null) e.append("note", note);
        try { mongo.insert(e, LEDGER); return true; } catch (DuplicateKeyException dup) { return false; }
    }

    /**
     * Reserves an approved order's value on every matching budget line. Returns what was reserved (empty when no line matches). Over budget: refused with the lines that don't fit, unless {@code overrideReason} is given and
     * the approver is a finance approver; an override is marked on the ledger.
     */
    public List<Map<String, Object>> reserve(OpsContext.Ctx c, PrcOrder o, String overrideReason) {
        List<Need> needs = needs(c, o);
        if (needs.isEmpty()) return List.of();
        List<String> done = new ArrayList<>(); List<Map<String, Object>> out = new ArrayList<>();
        boolean override = overrideReason != null && !overrideReason.isBlank();
        if (override && !isFinance(c)) throw OpsException.forbidden("Only a finance approver (an accountant or an accounting admin) can approve an order that is over budget.");
        if (override && overrideReason.trim().length() < 10) throw OpsException.invalid("REASON_REQUIRED", "Say why the order goes over budget (at least 10 characters).");
        try {
            for (Need n : needs) {
                String id = n.line().getString("_id"), key = "reserve:" + o.getId() + ":" + id;
                if (!entry(c, key, id, o.getId(), "RESERVE", n.amount(), override ? overrideReason.trim() : null, false)) { out.add(Map.of("budgetLine", n.line().getString("name"), "amount", n.amount(), "alreadyReserved", true)); continue; }
                BigDecimal limit = bd(n.line().get("amount")).subtract(n.amount());
                Query guard = Query.query(Criteria.where("_id").is(id).and("status").is("ACTIVE"));
                if (!override) guard.addCriteria(Criteria.where("committed").lte(dec(limit)));
                long ok = mongo.updateFirst(guard, new Update().inc("committed", dec(n.amount())).inc("reserved", dec(n.amount())), LINES).getModifiedCount();
                if (ok != 1) { mongo.remove(Query.query(Criteria.where("_id").is(key)), LEDGER); throw OpsException.conflict("OVER_BUDGET", "This order doesn't fit the budget line \"" + n.line().getString("name") + "\" (" + n.amount().toPlainString() + " asked, " + bd(n.line().get("amount")).subtract(bd(mongo.findOne(Query.query(Criteria.where("_id").is(id)), Document.class, LINES).get("committed"))).toPlainString() + " left). A finance approver can approve it with a reason.").with("budgetLine", n.line().getString("name")); }
                if (override) mongo.updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().set("override", true).set("note", overrideReason.trim()), LEDGER);
                done.add(id); out.add(Map.of("budgetLine", n.line().getString("name"), "amount", n.amount(), "override", override));
            }
        } catch (RuntimeException e) { for (String lid : done) undoReserve(c, o.getId(), lid); throw e; }
        return out;
    }

    private void undoReserve(OpsContext.Ctx c, String orderId, String lineId) {
        Document e = mongo.findOne(Query.query(Criteria.where("_id").is("reserve:" + orderId + ":" + lineId)), Document.class, LEDGER);
        if (e == null) return;
        BigDecimal x = bd(e.get("amount"));
        mongo.updateFirst(Query.query(Criteria.where("_id").is(lineId)), new Update().inc("committed", dec(x.negate())).inc("reserved", dec(x.negate())), LINES);
        mongo.remove(Query.query(Criteria.where("_id").is("reserve:" + orderId + ":" + lineId)), LEDGER);
    }

    /** Gives back whatever an order still holds (cancelled, or closed short). Safe to repeat. */
    public void release(OpsContext.Ctx c, String orderId, String why) {
        for (Document r : mongo.find(Query.query(org(c).and("orderId").is(orderId).and("type").is("RESERVE")), Document.class, LEDGER)) {
            String lineId = r.getString("lineId");
            BigDecimal held = bd(r.get("amount"));
            for (Document x : mongo.find(Query.query(org(c).and("orderId").is(orderId).and("lineId").is(lineId).and("type").in("CONSUME", "RELEASE", "UNCONSUME")), Document.class, LEDGER)) held = held.add("UNCONSUME".equals(x.getString("type")) ? bd(x.get("amount")) : bd(x.get("amount")).negate());
            if (held.signum() <= 0) continue;
            if (!entry(c, "release:" + orderId + ":" + lineId, lineId, orderId, "RELEASE", held, why, false)) continue;
            mongo.updateFirst(Query.query(Criteria.where("_id").is(lineId)), new Update().inc("committed", dec(held.negate())).inc("reserved", dec(held.negate())), LINES);
        }
    }

    /** Uses up budget for goods received (or billed): the reserved amount moves to consumed. {@code ref} (the receipt) makes it happen once. */
    public void consume(OpsContext.Ctx c, PrcOrder o, String ref, Map<String, BigDecimal> qtyByItem) {
        for (Document r : mongo.find(Query.query(org(c).and("orderId").is(o.getId()).and("type").is("RESERVE")), Document.class, LEDGER)) {
            String lineId = r.getString("lineId");
            Document bl = mongo.findOne(Query.query(Criteria.where("_id").is(lineId)), Document.class, LINES);
            if (bl == null) continue;
            BigDecimal sum = BigDecimal.ZERO;
            Map<String, InvItem> items = new HashMap<>(); for (InvItem it : mongo.find(Query.query(org(c)), InvItem.class)) items.put(it.getId(), it);
            for (PrcOrder.Line l : o.getLines()) {
                BigDecimal q = qtyByItem.get(l.getItemId()); if (q == null) continue;
                InvItem it = items.get(l.getItemId());
                if (bl.getString("itemId") != null && !bl.getString("itemId").equals(l.getItemId())) continue;
                if (bl.getString("category") != null && (it == null || it.getCategory() == null || !bl.getString("category").equalsIgnoreCase(it.getCategory().trim()))) continue;
                sum = sum.add(q.multiply(l.getUnitPrice()));
            }
            sum = sum.setScale(2, RoundingMode.HALF_UP);
            BigDecimal held = bd(r.get("amount"));
            for (Document x : mongo.find(Query.query(org(c).and("orderId").is(o.getId()).and("lineId").is(lineId).and("type").in("CONSUME", "RELEASE")), Document.class, LEDGER)) held = held.subtract(bd(x.get("amount")));
            BigDecimal use = sum.min(held);
            if (use.signum() <= 0) continue;
            if (!entry(c, "consume:" + ref + ":" + lineId, lineId, o.getId(), "CONSUME", use, null, false)) continue;
            mongo.updateFirst(Query.query(Criteria.where("_id").is(lineId)), new Update().inc("reserved", dec(use.negate())).inc("consumed", dec(use)), LINES);
        }
    }

    /** Takes back a consumption (a receipt that failed after the budget was used). */
    public void unconsume(OpsContext.Ctx c, String orderId, String ref) {
        for (Document x : mongo.find(Query.query(org(c).and("orderId").is(orderId).and("type").is("CONSUME").and("_id").regex("^consume:" + java.util.regex.Pattern.quote(ref) + ":")), Document.class, LEDGER)) {
            BigDecimal a = bd(x.get("amount")); String lineId = x.getString("lineId");
            if (!entry(c, "unconsume:" + ref + ":" + lineId, lineId, orderId, "UNCONSUME", a, null, false)) continue;
            mongo.updateFirst(Query.query(Criteria.where("_id").is(lineId)), new Update().inc("reserved", dec(a)).inc("consumed", dec(a.negate())), LINES);
        }
    }
}
