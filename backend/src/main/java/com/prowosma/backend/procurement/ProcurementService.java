package com.prowosma.backend.procurement;

import com.prowosma.backend.inventory.InventoryService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Suppliers and purchase orders. A person prepares an order, a different manager approves it, and receiving goods against it adds stock to inventory at the order price.
 * Receiving more than was ordered is refused. Supplier invoices, three-way matching, bidding and payments are not built yet, and nothing posts to accounting.
 */
@Service
public class ProcurementService {
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,39}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final MongoTemplate mongo;
    private final InventoryService inventory;
    private final com.prowosma.backend.inventory.InvPosting posting;
    private final org.springframework.beans.factory.ObjectProvider<PrcBudgets> budgetsProvider;

    public ProcurementService(MongoTemplate mongo, InventoryService inventory, com.prowosma.backend.inventory.InvPosting posting, org.springframework.beans.factory.ObjectProvider<PrcBudgets> budgets) { this.mongo = mongo; this.inventory = inventory; this.posting = posting; this.budgetsProvider = budgets; }
    private PrcBudgets budgets() { return budgetsProvider.getObject(); }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    // ───────────── suppliers ─────────────
    private Map<String, Object> supView(PrcSupplier s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("code", s.getCode()); m.put("name", s.getName()); m.put("email", s.getEmail()); m.put("phone", s.getPhone()); m.put("paymentTerms", s.getPaymentTerms()); m.put("status", s.getStatus()); m.put("notes", s.getNotes());
        return m;
    }

    public List<Map<String, Object>> suppliers(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcSupplier s : mongo.find(Query.query(org(c)).with(Sort.by("code")), PrcSupplier.class)) out.add(supView(s));
        return out;
    }

    public Map<String, Object> saveSupplier(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        PrcSupplier s = id == null ? new PrcSupplier() : mongo.findOne(Query.query(org(c).and("_id").is(id)), PrcSupplier.class);
        if (s == null) throw OpsException.notFound("supplier");
        if (id == null) {
            String code = str(b.get("code")).toUpperCase(Locale.ROOT);
            if (!CODE.matcher(code).matches()) throw OpsException.invalid("INVALID_CODE", "The code is up to 40 letters, digits or . _ / -.");
            s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setCode(code); s.setCreatedAt(Instant.now());
        }
        String name = str(b.get("name"));
        if (name.isEmpty() || name.length() > 150) throw OpsException.invalid("INVALID_NAME", "Give it a name of at most 150 characters.");
        s.setName(name);
        if (b.containsKey("email")) { String e = str(b.get("email")).toLowerCase(Locale.ROOT); if (!e.isEmpty() && (!EMAIL.matcher(e).matches() || e.length() > 254)) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid email."); s.setEmail(e.isEmpty() ? null : e); }
        if (b.containsKey("phone")) { String p = str(b.get("phone")); if (p.length() > 30) throw OpsException.invalid("INVALID_PHONE", "A phone number is at most 30 characters."); s.setPhone(p.isEmpty() ? null : p); }
        if (b.containsKey("paymentTerms")) { String p = str(b.get("paymentTerms")); if (p.length() > 100) throw OpsException.invalid("INVALID_TERMS", "Payment terms are at most 100 characters."); s.setPaymentTerms(p.isEmpty() ? null : p); }
        if (b.containsKey("notes")) { String n = str(b.get("notes")); if (n.length() > 1000) throw OpsException.invalid("INVALID_NOTES", "Notes are at most 1,000 characters."); s.setNotes(n.isEmpty() ? null : n); }
        if (b.containsKey("status")) {
            String st = str(b.get("status"));
            if (!Set.of("ONBOARDING", "APPROVED", "BLOCKED").contains(st)) throw OpsException.invalid("INVALID_STATUS", "Status is ONBOARDING, APPROVED or BLOCKED.");
            if (!st.equals(s.getStatus())) { s.setStatus(st); s.setStatusBy(c.email()); }
        }
        try { mongo.save(s); } catch (DuplicateKeyException d) { throw OpsException.conflict("CODE_EXISTS", "A supplier with that code already exists."); }
        return supView(s);
    }

    // ───────────── purchase orders ─────────────
    private Map<String, Object> orderView(PrcOrder o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId()); m.put("number", o.getNumber()); m.put("supplierId", o.getSupplierId()); m.put("warehouseId", o.getWarehouseId()); m.put("currency", o.getCurrency()); m.put("expectedDate", o.getExpectedDate());
        m.put("status", o.getStatus()); m.put("total", o.getTotal()); m.put("createdBy", o.getCreatedBy()); m.put("approvedBy", o.getApprovedBy()); m.put("decisionNote", o.getDecisionNote()); m.put("dimensions", o.getDimensions()); m.put("budgetOverrideReason", o.getBudgetOverrideReason());
        List<Map<String, Object>> ls = new ArrayList<>();
        for (PrcOrder.Line l : o.getLines()) ls.add(Map.of("itemId", l.getItemId(), "quantity", l.getQuantity(), "unitPrice", l.getUnitPrice(), "received", l.getReceived(), "remaining", l.getQuantity().subtract(l.getReceived())));
        m.put("lines", ls);
        return m;
    }

    private long nextNumber(OpsContext.Ctx c) {
        org.bson.Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":po")), new Update().inc("value", 1).setOnInsert("organizationId", c.org()), FindAndModifyOptions.options().upsert(true).returnNew(true), org.bson.Document.class, "prc_counters");
        return ((Number) d.get("value")).longValue();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> createOrder(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        PrcSupplier sup = mongo.findOne(Query.query(org(c).and("_id").is(str(b.get("supplierId")))), PrcSupplier.class);
        if (sup == null) throw OpsException.invalid("INVALID_SUPPLIER", "Choose a supplier.");
        if (!"APPROVED".equals(sup.getStatus())) throw OpsException.conflict("SUPPLIER_NOT_APPROVED", "Orders can only go to approved suppliers.");
        if (!mongo.exists(Query.query(org(c).and("_id").is(str(b.get("warehouseId"))).and("active").is(true)), com.prowosma.backend.inventory.InvWarehouse.class)) throw OpsException.invalid("INVALID_WAREHOUSE", "Choose an active warehouse to deliver to.");
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code.");
        String exp = str(b.get("expectedDate"));
        if (!exp.isEmpty()) { try { LocalDate.parse(exp); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", "Enter the expected date as year-month-day."); } }
        if (!(b.get("lines") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 100) throw OpsException.invalid("INVALID_LINES", "Add 1 to 100 lines.");
        PrcOrder o = new PrcOrder(); o.setId(UUID.randomUUID().toString()); o.setOrganizationId(c.org()); o.setSupplierId(sup.getId()); o.setWarehouseId(str(b.get("warehouseId"))); o.setCurrency(cur); o.setExpectedDate(exp.isEmpty() ? null : exp);
        BigDecimal total = BigDecimal.ZERO; Set<String> seen = new HashSet<>();
        for (Object r : raw) {
            Map<String, Object> m = (Map<String, Object>) r;
            String itemId = str(m.get("itemId"));
            com.prowosma.backend.inventory.InvItem item = mongo.findOne(Query.query(org(c).and("_id").is(itemId).and("active").is(true).and("kind").is("GOODS")), com.prowosma.backend.inventory.InvItem.class);
            if (item == null) throw OpsException.invalid("INVALID_ITEM", "Every line needs an active stocked item.");
            if (!seen.add(itemId)) throw OpsException.invalid("DUPLICATE_ITEM", "Each item can appear once. Combine the quantities.");
            PrcOrder.Line l = new PrcOrder.Line(); l.setItemId(itemId); l.setQuantity(InventoryService.qty(m.get("quantity"), "The quantity", false));
            BigDecimal price = InventoryService.cost(m.get("unitPrice"), "The unit price"); l.setUnitPrice(price);
            total = total.add(l.getQuantity().multiply(price)); o.getLines().add(l);
        }
        for (String k : List.of("department", "costCentre", "project")) { String v = str(b.get(k)); if (v.length() > 100) throw OpsException.invalid("INVALID_DIMENSION", "A " + k + " is at most 100 characters."); if (!v.isEmpty()) o.getDimensions().put(k, v.toLowerCase(Locale.ROOT)); }
        o.setTotal(total.setScale(2, RoundingMode.HALF_UP)); o.setCreatedBy(c.email()); o.setCreatedAt(Instant.now()); o.setNumber(String.format("PO-%05d", nextNumber(c)));
        mongo.insert(o);
        return orderView(o);
    }

    public List<Map<String, Object>> orders(OpsContext.Ctx c, String status) {
        Query q = Query.query(org(c));
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcOrder o : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), PrcOrder.class)) out.add(orderView(o));
        return out;
    }

    private PrcOrder step(OpsContext.Ctx c, String id, Set<String> from, String to, Update extra) {
        PrcOrder o = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").in(from)), extra.set("status", to), FindAndModifyOptions.options().returnNew(true), PrcOrder.class);
        if (o == null) {
            if (!mongo.exists(Query.query(org(c).and("_id").is(id)), PrcOrder.class)) throw OpsException.notFound("order");
            throw OpsException.conflict("WRONG_STATE", "This order can't be moved to " + to.toLowerCase().replace('_', ' ') + " from where it is.");
        }
        return o;
    }

    public Map<String, Object> submit(OpsContext.Ctx c, String id) { c.requireManager(); return orderView(step(c, id, Set.of("DRAFT"), "PENDING_APPROVAL", new Update())); }

    /** A different manager from the one who prepared it decides. */
    public Map<String, Object> decide(OpsContext.Ctx c, String id, boolean approve, String note) { return decide(c, id, approve, note, null); }

    /** {@code overBudgetReason}: approve an order that doesn't fit its budget lines. Only a finance approver may, and the reason is kept on the order and the ledger. */
    public Map<String, Object> decide(OpsContext.Ctx c, String id, boolean approve, String note, String overBudgetReason) {
        c.requireManager();
        PrcOrder o = mongo.findOne(Query.query(org(c).and("_id").is(id)), PrcOrder.class);
        if (o == null) throw OpsException.notFound("order");
        if (c.email().equalsIgnoreCase(o.getCreatedBy())) throw OpsException.forbidden("You can't approve an order you prepared.");
        String n = str(note);
        if (!approve && n.isEmpty()) throw OpsException.invalid("INVALID_NOTE", "Say why it is rejected.");
        if (n.length() > 300) throw OpsException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        PrcOrder done = step(c, id, Set.of("PENDING_APPROVAL"), approve ? "APPROVED" : "REJECTED", new Update().set("approvedBy", c.email()).set("decisionNote", n.isEmpty() ? null : n).set("budgetOverrideReason", overBudgetReason == null || overBudgetReason.isBlank() ? null : overBudgetReason.trim()));
        if (approve) {
            try { budgets().reserve(c, done, overBudgetReason); }
            catch (RuntimeException e) { mongo.updateFirst(Query.query(org(c).and("_id").is(id).and("status").is("APPROVED")), new Update().set("status", "PENDING_APPROVAL").unset("approvedBy").unset("budgetOverrideReason"), PrcOrder.class); throw e; }
        }
        return orderView(done);
    }

    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        c.requireManager();
        PrcOrder o = mongo.findOne(Query.query(org(c).and("_id").is(id)), PrcOrder.class);
        if (o == null) throw OpsException.notFound("order");
        if (o.getLines().stream().anyMatch(l -> l.getReceived().signum() > 0)) throw OpsException.conflict("ALREADY_RECEIVED", "Goods have already been received against this order.");
        PrcOrder done = step(c, id, Set.of("DRAFT", "PENDING_APPROVAL", "APPROVED"), "CANCELLED", new Update());
        budgets().release(c, id, "Order cancelled");
        return orderView(done);
    }

    /**
     * Records goods received. Over-receiving is refused. The order's received quantities are claimed first with a version check, then stock is added at the order price;
     * if adding stock fails, the claim is undone so the order and the stock never disagree.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> receive(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        if (!(b.get("lines") instanceof List<?> raw) || raw.isEmpty()) throw OpsException.invalid("INVALID_LINES", "Say what arrived.");
        Map<String, BigDecimal> got = new LinkedHashMap<>();
        for (Object r : raw) { Map<String, Object> m = (Map<String, Object>) r; String item = str(m.get("itemId")); if (got.containsKey(item)) throw OpsException.invalid("DUPLICATE_ITEM", "Each item once."); got.put(item, InventoryService.qty(m.get("quantity"), "The quantity", false)); }
        PrcOrder o = null;
        for (int attempt = 0; attempt < 6 && o == null; attempt++) {
            PrcOrder cur = mongo.findOne(Query.query(org(c).and("_id").is(id)), PrcOrder.class);
            if (cur == null) throw OpsException.notFound("order");
            if (!Set.of("APPROVED", "PARTIALLY_RECEIVED").contains(cur.getStatus())) throw OpsException.conflict("NOT_RECEIVABLE", "Only an approved order can receive goods.");
            for (Map.Entry<String, BigDecimal> g : got.entrySet()) {
                PrcOrder.Line l = cur.getLines().stream().filter(x -> x.getItemId().equals(g.getKey())).findFirst().orElseThrow(() -> OpsException.invalid("NOT_ON_ORDER", "That item isn't on this order."));
                if (l.getReceived().add(g.getValue()).compareTo(l.getQuantity()) > 0) throw OpsException.conflict("OVER_RECEIPT", "That is more than was ordered.").with("remaining", l.getQuantity().subtract(l.getReceived()));
                l.setReceived(l.getReceived().add(g.getValue()));
            }
            boolean all = cur.getLines().stream().allMatch(l -> l.getReceived().compareTo(l.getQuantity()) == 0);
            cur.setStatus(all ? "RECEIVED" : "PARTIALLY_RECEIVED"); if (all) cur.setReceivedAt(Instant.now());
            try { o = mongo.save(cur); } catch (OptimisticLockingFailureException again) { /* read again */ }
        }
        if (o == null) throw OpsException.conflict("BUSY", "Someone else is receiving against this order. Try again.");
        List<String> done = new ArrayList<>();
        String receiptId = UUID.randomUUID().toString();
        Map<String, InventoryService.Lots> lotsOf = new HashMap<>();
        for (Object r0 : raw) { Map<String, Object> m = (Map<String, Object>) r0; lotsOf.put(str(m.get("itemId")), lotsFrom(m)); }
        try {
            for (Map.Entry<String, BigDecimal> g : got.entrySet()) {
                BigDecimal price = o.getLines().stream().filter(x -> x.getItemId().equals(g.getKey())).findFirst().get().getUnitPrice();
                inventory.receive(c, g.getKey(), o.getWarehouseId(), g.getValue(), price, null, lotsOf.getOrDefault(g.getKey(), InventoryService.Lots.NONE), o.getNumber(), "Goods receipt", receiptId);
                done.add(g.getKey());
            }
        } catch (RuntimeException e) {
            // put back what was already added (that receipt's own cost layers and lots) and undo the claim
            for (String item : done) inventory.reverseReceipt(c, item, o.getWarehouseId(), got.get(item), o.getNumber(), "Receipt undone after a failure", lotsOf.getOrDefault(item, InventoryService.Lots.NONE));
            undoClaim(c, id, got);
            throw e;
        }
        PrcReceipt r = new PrcReceipt(); r.setId(receiptId); r.setOrganizationId(c.org()); r.setOrderId(id); r.setNote(str(b.get("note")).isEmpty() ? null : str(b.get("note"))); r.setBy(c.email()); r.setAt(Instant.now());
        for (Map.Entry<String, BigDecimal> g : got.entrySet()) { PrcReceipt.Line l = new PrcReceipt.Line(); l.setItemId(g.getKey()); l.setQuantity(g.getValue()); r.getLines().add(l); }
        mongo.insert(r);
        Map<String, Object> out = orderView(o);
        try { if ("RECEIPT".equals(budgets().consumeOn(c))) budgets().consume(c, o, receiptId, got); }
        catch (RuntimeException e) { out.put("budgetNote", "The goods are received but the budget could not be updated: " + e.getMessage()); }
        out.put("receiptId", receiptId);
        try { Map<String, Object> j = posting.postReceiptJournal(c, receiptId); if (j != null) out.put("receiptJournal", j); } catch (RuntimeException e) { out.put("receiptJournal", Map.of("status", "PENDING", "message", String.valueOf(e.getMessage()))); }
        return out;
    }

    /** Ends an order that will never be fully delivered: what was received stands, the rest of its budget is given back. */
    public Map<String, Object> closeShort(OpsContext.Ctx c, String id, String reason) {
        c.requireManager();
        String why = str(reason);
        if (why.length() < 5 || why.length() > 300) throw OpsException.invalid("REASON_REQUIRED", "Say why it is closed short (5 to 300 characters).");
        PrcOrder o = step(c, id, Set.of("PARTIALLY_RECEIVED"), "CLOSED_SHORT", new Update().set("decisionNote", why));
        budgets().release(c, id, "Closed short: " + why);
        return orderView(o);
    }

    /** Batch or serial numbers a receipt line names: lotNo, expiryDate, serials. Absent for untracked items. */
    @SuppressWarnings("unchecked")
    private static InventoryService.Lots lotsFrom(Map<String, Object> m) {
        List<String> serials = new ArrayList<>();
        if (m.get("serials") instanceof List<?> l) for (Object x : l) serials.add(str(x));
        String lot = str(m.get("lotNo")), exp = str(m.get("expiryDate"));
        return new InventoryService.Lots(lot.isEmpty() ? null : lot, exp.isEmpty() ? null : exp, serials, false);
    }

    private void undoClaim(OpsContext.Ctx c, String id, Map<String, BigDecimal> got) {
        for (int attempt = 0; attempt < 6; attempt++) {
            PrcOrder cur = mongo.findOne(Query.query(org(c).and("_id").is(id)), PrcOrder.class);
            if (cur == null) return;
            for (PrcOrder.Line l : cur.getLines()) if (got.containsKey(l.getItemId())) l.setReceived(l.getReceived().subtract(got.get(l.getItemId())));
            boolean any = cur.getLines().stream().anyMatch(l -> l.getReceived().signum() > 0);
            cur.setStatus(any ? "PARTIALLY_RECEIVED" : "APPROVED"); cur.setReceivedAt(null);
            try { mongo.save(cur); return; } catch (OptimisticLockingFailureException again) { /* retry */ }
        }
    }

    /** Per supplier: orders, share received in full, share of receipts that arrived by the expected date. Counts only; no scoring or ranking. */
    public List<Map<String, Object>> performance(OpsContext.Ctx c) {
        Map<String, long[]> by = new HashMap<>();
        Map<String, PrcOrder> orders = new HashMap<>();
        for (PrcOrder o : mongo.find(Query.query(org(c).and("status").in("APPROVED", "PARTIALLY_RECEIVED", "RECEIVED")), PrcOrder.class)) { orders.put(o.getId(), o); long[] a = by.computeIfAbsent(o.getSupplierId(), k -> new long[4]); a[0]++; if ("RECEIVED".equals(o.getStatus())) a[1]++; }
        for (PrcReceipt r : mongo.find(Query.query(org(c)), PrcReceipt.class)) {
            PrcOrder o = orders.get(r.getOrderId());
            if (o == null || o.getExpectedDate() == null) continue;
            long[] a = by.computeIfAbsent(o.getSupplierId(), k -> new long[4]); a[2]++;
            if (r.getAt().atZone(java.time.ZoneOffset.UTC).toLocalDate().toString().compareTo(o.getExpectedDate()) <= 0) a[3]++;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcSupplier s : mongo.find(Query.query(org(c)).with(Sort.by("name")), PrcSupplier.class)) {
            long[] a = by.getOrDefault(s.getId(), new long[4]);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("supplierId", s.getId()); m.put("supplier", s.getName()); m.put("orders", a[0]); m.put("receivedInFull", a[1]); m.put("receiptsWithDate", a[2]); m.put("onTime", a[3]);
            out.add(m);
        }
        return out;
    }
}
