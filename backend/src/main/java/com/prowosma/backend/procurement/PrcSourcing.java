package com.prowosma.backend.procurement;

import com.prowosma.backend.inventory.InvItem;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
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

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Before an order: purchase requisitions (anyone may ask, a different manager approves, with a check against the published budget) and requests for quotation
 * (quotes recorded per supplier, compared side by side, one awarded into a draft purchase order). Nothing is sent to a supplier from here: quotes are typed in by a manager.
 * The budget is the company-wide monthly expense figure of the published plan, so the check is coarse: it is not per department or per item.
 */
@Service
public class PrcSourcing {
    static final String REQS = "prc_requisitions", RFQS = "prc_rfqs", BUDGETS = "acc_budgets";
    private final OpsStore store;
    private final MongoTemplate mongo;
    private final ProcurementService orders;

    public PrcSourcing(OpsStore store, MongoTemplate mongo, ProcurementService orders) { this.store = store; this.mongo = mongo; this.orders = orders; }

    private Document item(OpsContext.Ctx c, String id) {
        InvItem i = mongo.findOne(Query.query(org(c).and("_id").is(id).and("active").is(true).and("kind").is("GOODS")), InvItem.class);
        if (i == null) throw OpsException.invalid("INVALID_ITEM", "Every line needs an active stocked item.");
        return new Document("itemId", i.getId()).append("sku", i.getSku()).append("name", i.getName());
    }

    // ───────────── requisitions ─────────────
    @SuppressWarnings("unchecked")
    public Map<String, Object> createRequisition(OpsContext.Ctx c, Map<String, Object> b) {
        String title = text(b, "title", 150, true);
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code.");
        LocalDate needed = date(b.get("neededBy"), "The needed-by date", true);
        if (!(b.get("lines") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 100) throw OpsException.invalid("INVALID_LINES", "Add 1 to 100 lines.");
        List<Document> lines = new ArrayList<>(); Set<String> seen = new HashSet<>(); BigDecimal total = BigDecimal.ZERO;
        for (Object r : raw) {
            Map<String, Object> m = (Map<String, Object>) r;
            Document l = item(c, str(m.get("itemId")));
            if (!seen.add(l.getString("itemId"))) throw OpsException.invalid("DUPLICATE_ITEM", "Each item can appear once. Combine the quantities.");
            BigDecimal q = num(m.get("quantity"), "The quantity", 3, false, true), p = num(m.get("estimatedPrice"), "The estimated price", 4, true, false);
            l.append("quantity", dec(q)); if (p != null) { l.append("estimatedPrice", dec(p)); total = total.add(q.multiply(p)); }
            lines.add(l);
        }
        Document d = new Document("number", String.format("REQ-%05d", store.next(c, "req"))).append("title", title).append("currency", cur).append("neededBy", needed.toString()).append("lines", lines)
                .append("estimatedTotal", dec(total.setScale(2, RoundingMode.HALF_UP))).append("status", "DRAFT").append("requester", c.email());
        store.insert(c, REQS, d);
        return view(d);
    }

    public Map<String, Object> submitRequisition(OpsContext.Ctx c, String id) {
        Document d = store.get(c, REQS, id, "requisition");
        if (!c.email().equals(d.getString("requester"))) throw OpsException.forbidden("Only the person who asked can submit it.");
        if (!store.claim(c, REQS, id, List.of("DRAFT"), new Update().set("status", "PENDING").set("budgetCheck", budgetCheck(c, d, id)))) throw OpsException.conflict("WRONG_STATE", "Only a draft can be submitted.");
        return view(store.get(c, REQS, id, "requisition"));
    }

    /** The estimated total against the published budget's expense for the month it is needed, with what other approved requisitions already take from that month. */
    Document budgetCheck(OpsContext.Ctx c, Document d, String selfId) {
        BigDecimal est = bd(d.get("estimatedTotal"));
        String month = d.getString("neededBy").substring(0, 7), year = month.substring(0, 4);
        Document bud = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + year)), Document.class, BUDGETS);
        Document out = new Document("month", month).append("estimated", dec(est));
        if (bud == null) return out.append("status", "NO_BUDGET").append("note", "No budget is published for " + year + ".");
        if (!d.getString("currency").equalsIgnoreCase(bud.getString("currency"))) return out.append("status", "CURRENCY_DIFFERS").append("note", "The budget is in " + bud.getString("currency") + ".");
        BigDecimal budget = BigDecimal.ZERO;
        for (Object m : (List<?>) bud.get("months")) if (m instanceof Document md && month.equals(md.getString("month"))) budget = bd(md.get("expense"));
        BigDecimal taken = BigDecimal.ZERO;
        for (Document o : store.list(c, REQS, Criteria.where("status").in("APPROVED", "ORDERED").and("neededBy").regex("^" + month).and("_id").ne(selfId), null, 5000)) taken = taken.add(bd(o.get("estimatedTotal")));
        BigDecimal left = budget.subtract(taken);
        return out.append("status", est.compareTo(left) > 0 ? "OVER" : "WITHIN").append("budget", dec(budget)).append("alreadyApproved", dec(taken)).append("remaining", dec(left)).append("source", bud.getString("planName"));
    }

    public Map<String, Object> decideRequisition(OpsContext.Ctx c, String id, boolean approve, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, REQS, id, "requisition");
        if (c.email().equals(d.getString("requester"))) throw OpsException.forbidden("You can't decide your own requisition.");
        String note = text(b == null ? new Document() : b, "note", 300, !approve);
        Document bc = d.get("budgetCheck") instanceof Document x ? x : new Document();
        if (approve && "OVER".equals(bc.getString("status")) && note == null) throw OpsException.conflict("OVER_BUDGET", "This is over the budget left for " + bc.getString("month") + ". Approve with a note saying why, or reject it.");
        Update u = new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decidedAt", new Date());
        if (note != null) u.set("decisionNote", note);
        if (!store.claim(c, REQS, id, List.of("PENDING"), u)) throw OpsException.conflict("WRONG_STATE", "Only a requisition waiting for a decision can be decided.");
        store.audit(c, "procurement", "requisition", id, approve ? "APPROVED" : "REJECTED", note);
        return view(store.get(c, REQS, id, "requisition"));
    }

    public Map<String, Object> cancelRequisition(OpsContext.Ctx c, String id) {
        Document d = store.get(c, REQS, id, "requisition");
        if (!c.email().equals(d.getString("requester")) && !c.manager()) throw OpsException.forbidden("Only the requester or a manager can cancel it.");
        if (!store.claim(c, REQS, id, List.of("DRAFT", "PENDING", "APPROVED"), new Update().set("status", "CANCELLED"))) throw OpsException.conflict("WRONG_STATE", "This requisition can't be cancelled now.");
        return view(store.get(c, REQS, id, "requisition"));
    }

    public List<Map<String, Object>> requisitions(OpsContext.Ctx c, String status) {
        Criteria cr = new Criteria();
        if (status != null && !status.isBlank()) cr = Criteria.where("status").is(status);
        if (!c.manager()) cr = new Criteria().andOperator(cr, Criteria.where("requester").is(c.email()));
        return OpsStore.views(store.list(c, REQS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 300));
    }

    // ───────────── requests for quotation ─────────────
    @SuppressWarnings("unchecked")
    public Map<String, Object> createRfq(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document req = null; List<Document> lines = new ArrayList<>();
        String reqId = str(b.get("requisitionId"));
        if (!reqId.isEmpty()) {
            req = store.get(c, REQS, reqId, "requisition");
            if (!"APPROVED".equals(req.getString("status"))) throw OpsException.conflict("NOT_APPROVED", "Only an approved requisition can be sent out for quotation.");
            for (Document l : (List<Document>) req.get("lines")) lines.add(new Document("itemId", l.getString("itemId")).append("sku", l.getString("sku")).append("name", l.getString("name")).append("quantity", l.get("quantity")));
        } else {
            if (!(b.get("lines") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 100) throw OpsException.invalid("INVALID_LINES", "Add 1 to 100 lines.");
            Set<String> seen = new HashSet<>();
            for (Object r : raw) { Map<String, Object> m = (Map<String, Object>) r; Document l = item(c, str(m.get("itemId"))); if (!seen.add(l.getString("itemId"))) throw OpsException.invalid("DUPLICATE_ITEM", "Each item can appear once."); lines.add(l.append("quantity", dec(num(m.get("quantity"), "The quantity", 3, false, true)))); }
        }
        List<String> sup = new ArrayList<>();
        if (b.get("supplierIds") instanceof List<?> sl) for (Object o : sl) {
            String sid = str(o); PrcSupplier s = mongo.findOne(Query.query(org(c).and("_id").is(sid)), PrcSupplier.class);
            if (s == null || !"APPROVED".equals(s.getStatus())) throw OpsException.invalid("INVALID_SUPPLIER", "Invite approved suppliers only.");
            if (!sup.contains(sid)) sup.add(sid);
        }
        if (sup.size() < 2 || sup.size() > 20) throw OpsException.invalid("INVALID_SUPPLIERS", "Invite 2 to 20 suppliers to compare.");
        Document d = new Document("number", String.format("RFQ-%05d", store.next(c, "rfq"))).append("title", text(b, "title", 150, true)).append("requisitionId", req == null ? null : req.getString("_id"))
                .append("lines", lines).append("supplierIds", sup).append("quotes", new ArrayList<Document>()).append("status", "OPEN").append("closesOn", date(b.get("closesOn"), "The closing date", false) == null ? null : str(b.get("closesOn")));
        store.insert(c, RFQS, d);
        return view(d);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> recordQuote(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document rfq = store.get(c, RFQS, id, "RFQ");
        if (!"OPEN".equals(rfq.getString("status"))) throw OpsException.conflict("NOT_OPEN", "This request is closed.");
        String sid = str(b.get("supplierId"));
        if (!((List<String>) rfq.get("supplierIds")).contains(sid)) throw OpsException.invalid("NOT_INVITED", "That supplier wasn't invited.");
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code.");
        LocalDate valid = date(b.get("validUntil"), "The valid-until date", true);
        if (!(b.get("lines") instanceof List<?> raw) || raw.isEmpty()) throw OpsException.invalid("INVALID_LINES", "Give a price for at least one item.");
        Set<String> wanted = new HashSet<>(); for (Document l : (List<Document>) rfq.get("lines")) wanted.add(l.getString("itemId"));
        List<Document> ql = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Object r : raw) {
            Map<String, Object> m = (Map<String, Object>) r; String itemId = str(m.get("itemId"));
            if (!wanted.contains(itemId) || !seen.add(itemId)) throw OpsException.invalid("INVALID_ITEM", "Quote only the items asked for, once each.");
            ql.add(new Document("itemId", itemId).append("unitPrice", dec(num(m.get("unitPrice"), "The unit price", 4, false, true))));
        }
        Document q = new Document("supplierId", sid).append("currency", cur).append("validUntil", valid.toString()).append("leadDays", b.get("leadDays") == null ? null : Integer.valueOf(str(b.get("leadDays")).isEmpty() ? "0" : str(b.get("leadDays")))).append("terms", text(b, "terms", 300, false)).append("lines", ql).append("recordedBy", c.email()).append("recordedAt", new Date());
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().pull("quotes", new Document("supplierId", sid)), RFQS);       // a new quote from the same supplier replaces the old one
        mongo.updateFirst(Query.query(org(c).and("_id").is(id).and("status").is("OPEN")), new Update().push("quotes", q), RFQS);
        store.audit(c, "procurement", "rfq", id, "QUOTE_RECORDED", sid);
        return view(store.get(c, RFQS, id, "RFQ"));
    }

    /** Each supplier's quote priced against the lines asked for. Only a quote that covers every line, is still valid and is in one currency can be compared on total; the lowest of those is marked. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> comparison(OpsContext.Ctx c, String id) {
        Document rfq = store.get(c, RFQS, id, "RFQ");
        String today = LocalDate.now().toString();
        List<Document> lines = (List<Document>) rfq.get("lines");
        List<Map<String, Object>> rows = new ArrayList<>(); BigDecimal best = null; String bestSupplier = null;
        for (Document q : (List<Document>) rfq.get("quotes")) {
            Map<String, BigDecimal> price = new HashMap<>(); for (Document l : (List<Document>) q.get("lines")) price.put(l.getString("itemId"), bd(l.get("unitPrice")));
            BigDecimal total = BigDecimal.ZERO; boolean complete = true; List<Map<String, Object>> per = new ArrayList<>();
            for (Document l : lines) {
                BigDecimal p = price.get(l.getString("itemId")); Map<String, Object> m = new LinkedHashMap<>(); m.put("itemId", l.getString("itemId")); m.put("unitPrice", p);
                if (p == null) complete = false; else total = total.add(p.multiply(bd(l.get("quantity")))); per.add(m);
            }
            boolean valid = q.getString("validUntil").compareTo(today) >= 0;
            Map<String, Object> row = new LinkedHashMap<>(); row.put("supplierId", q.getString("supplierId")); row.put("currency", q.getString("currency")); row.put("validUntil", q.getString("validUntil")); row.put("expired", !valid);
            row.put("leadDays", q.get("leadDays")); row.put("terms", q.getString("terms")); row.put("complete", complete); row.put("lines", per); row.put("total", complete ? total.setScale(2, RoundingMode.HALF_UP) : null); row.put("lowest", false);
            rows.add(row);
        }
        String cur = rows.isEmpty() ? null : (String) rows.get(0).get("currency");
        boolean mixed = rows.stream().anyMatch(r -> !Objects.equals(r.get("currency"), rows.get(0).get("currency")));
        if (!mixed) for (Map<String, Object> r : rows) if ((Boolean) r.get("complete") && !(Boolean) r.get("expired")) { BigDecimal t = (BigDecimal) r.get("total"); if (best == null || t.compareTo(best) < 0) { best = t; bestSupplier = (String) r.get("supplierId"); } }
        for (Map<String, Object> r : rows) r.put("lowest", r.get("supplierId").equals(bestSupplier));
        Map<String, Object> out = new LinkedHashMap<>(); out.put("rfqId", id); out.put("number", rfq.getString("number")); out.put("status", rfq.getString("status")); out.put("quotes", rows);
        out.put("note", mixed ? "The quotes are in different currencies, so no total is marked lowest. Nothing is converted." : "Only quotes that cover every line and haven't expired are marked lowest.");
        return out;
    }

    /** Awards the request to one supplier: a draft purchase order is made at that supplier's quoted prices. Choosing a supplier that isn't the lowest needs a written reason. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> award(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document rfq = store.get(c, RFQS, id, "RFQ");
        if (!"OPEN".equals(rfq.getString("status"))) throw OpsException.conflict("NOT_OPEN", "This request has already been awarded or closed.");
        String sid = str(b.get("supplierId"));
        Map<String, Object> cmp = comparison(c, id);
        Map<String, Object> row = ((List<Map<String, Object>>) cmp.get("quotes")).stream().filter(r -> sid.equals(r.get("supplierId"))).findFirst().orElseThrow(() -> OpsException.invalid("NO_QUOTE", "That supplier hasn't quoted."));
        if (!(Boolean) row.get("complete")) throw OpsException.conflict("QUOTE_INCOMPLETE", "That quote doesn't cover every line.");
        if ((Boolean) row.get("expired")) throw OpsException.conflict("QUOTE_EXPIRED", "That quote has expired.");
        boolean anyLowest = ((List<Map<String, Object>>) cmp.get("quotes")).stream().anyMatch(r -> (Boolean) r.get("lowest"));
        String why = text(b, "reason", 300, false);
        if (anyLowest && !(Boolean) row.get("lowest") && why == null) throw OpsException.conflict("REASON_REQUIRED", "That isn't the lowest quote. Say why it is chosen, in at most 300 characters.");
        List<Map<String, Object>> ol = new ArrayList<>();
        Map<String, BigDecimal> qty = new HashMap<>(); for (Document l : (List<Document>) rfq.get("lines")) qty.put(l.getString("itemId"), bd(l.get("quantity")));
        for (Map<String, Object> l : (List<Map<String, Object>>) row.get("lines")) ol.add(Map.of("itemId", l.get("itemId"), "quantity", qty.get((String) l.get("itemId")).toPlainString(), "unitPrice", ((BigDecimal) l.get("unitPrice")).toPlainString()));
        if (!store.claim(c, RFQS, id, List.of("OPEN"), new Update().set("status", "AWARDED").set("awardedTo", sid).set("awardedBy", c.email()).set("awardReason", why))) throw OpsException.conflict("NOT_OPEN", "This request has already been awarded or closed.");
        Map<String, Object> order;
        try { order = orders.createOrder(c, Map.of("supplierId", sid, "warehouseId", str(b.get("warehouseId")), "currency", row.get("currency"), "expectedDate", rfq.get("closesOn") == null ? "" : "", "lines", ol)); }
        catch (RuntimeException e) { store.claim(c, RFQS, id, List.of("AWARDED"), new Update().set("status", "OPEN").unset("awardedTo").unset("awardedBy").unset("awardReason")); throw e; }
        store.claim(c, RFQS, id, List.of("AWARDED"), new Update().set("orderId", order.get("id")).set("orderNumber", order.get("number")));
        if (rfq.getString("requisitionId") != null) store.claim(c, REQS, rfq.getString("requisitionId"), List.of("APPROVED"), new Update().set("status", "ORDERED").set("orderId", order.get("id")));
        store.audit(c, "procurement", "rfq", id, "AWARDED", sid + (why == null ? "" : ": " + why));
        return view(store.get(c, RFQS, id, "RFQ"));
    }

    public List<Map<String, Object>> rfqs(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, RFQS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }
}
