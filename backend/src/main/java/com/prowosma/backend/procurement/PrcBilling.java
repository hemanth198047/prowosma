package com.prowosma.backend.procurement;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccPayables;
import com.prowosma.backend.accounting.app.AccPeriods;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccBill;
import com.prowosma.backend.inventory.InvItem;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * From a goods receipt to a DRAFT supplier bill in accounting, and a three-way match (ordered / received / billed) for an order.
 * The bill is only a draft: a person reviews it and posts it in accounting as usual. One bill per receipt. Nothing here posts a journal.
 * Bill lines are described "SKU - name", and the match reads the bills' current lines by that description, so a line that was renamed shows as unmatched.
 */
@Service
public class PrcBilling {
    private final MongoTemplate mongo;
    private final AccContext accCtx;
    private final AccPayables payables;
    private final AccPeriods periods;

    public PrcBilling(MongoTemplate mongo, AccContext accCtx, AccPayables payables, AccPeriods periods) { this.mongo = mongo; this.accCtx = accCtx; this.payables = payables; this.periods = periods; }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    public List<Map<String, Object>> receipts(OpsContext.Ctx c, String orderId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcReceipt r : mongo.find(Query.query(org(c).and("orderId").is(orderId)).with(org.springframework.data.domain.Sort.by("at")), PrcReceipt.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId()); m.put("at", r.getAt() == null ? null : r.getAt().toString()); m.put("by", r.getBy()); m.put("note", r.getNote());
            m.put("billId", "PENDING".equals(r.getBillId()) ? null : r.getBillId());
            List<Map<String, Object>> lines = new ArrayList<>();
            for (PrcReceipt.Line l : r.getLines()) lines.add(Map.of("itemId", l.getItemId(), "quantity", l.getQuantity()));
            m.put("lines", lines);
            out.add(m);
        }
        return out;
    }

    private String describe(OpsContext.Ctx c, String itemId) {
        InvItem i = mongo.findOne(Query.query(org(c).and("_id").is(itemId)), InvItem.class);
        return i == null ? itemId : i.getSku() + " - " + i.getName();
    }

    /** Makes the draft bill for a receipt. Asking again for the same receipt returns the bill already made. */
    public Map<String, Object> draftBill(OpsContext.Ctx c, String receiptId, Map<String, Object> b) {
        c.requireManager();
        PrcReceipt r = mongo.findOne(Query.query(org(c).and("_id").is(receiptId)), PrcReceipt.class);
        if (r == null) throw OpsException.notFound("receipt");
        if (r.getBillId() != null && !"PENDING".equals(r.getBillId())) return Map.of("billId", r.getBillId(), "created", false);
        PrcOrder o = mongo.findOne(Query.query(org(c).and("_id").is(r.getOrderId())), PrcOrder.class);
        if (o == null) throw OpsException.notFound("order");
        String vendorId = str(b.get("vendorId")), accountId = str(b.get("accountId"));
        if (vendorId.isEmpty() || accountId.isEmpty()) throw OpsException.invalid("CHOOSE_VENDOR_AND_ACCOUNT", "Choose the accounting vendor and the account the goods are booked to.");
        String due = str(b.get("dueDate")).isEmpty() ? null : str(b.get("dueDate"));
        List<AccPayables.LineIn> lines = new ArrayList<>();
        for (PrcReceipt.Line l : r.getLines()) {
            PrcOrder.Line ol = o.getLines().stream().filter(x -> x.getItemId().equals(l.getItemId())).findFirst().orElseThrow(() -> OpsException.conflict("NOT_ON_ORDER", "A received item is no longer on the order."));
            lines.add(new AccPayables.LineIn(describe(c, l.getItemId()), l.getQuantity(), ol.getUnitPrice(), accountId, null));
        }
        if (mongo.updateFirst(Query.query(org(c).and("_id").is(receiptId).and("billId").is(null)), new Update().set("billId", "PENDING"), PrcReceipt.class).getModifiedCount() == 0) {
            PrcReceipt again = mongo.findOne(Query.query(org(c).and("_id").is(receiptId)), PrcReceipt.class);
            if (again != null && again.getBillId() != null && !"PENDING".equals(again.getBillId())) return Map.of("billId", again.getBillId(), "created", false);
            throw OpsException.conflict("BUSY", "A bill is being made for this receipt. Try again in a moment.");
        }
        try {
            AccContext.Ctx ac = accCtx.of(c.email());
            String base = periods.settings(ac).getBaseCurrency();
            if (o.getCurrency() != null && !base.equalsIgnoreCase(o.getCurrency())) throw OpsException.conflict("CURRENCY_MISMATCH", "The order is in " + o.getCurrency() + " but the books are kept in " + base + ". Make the bill in accounting by hand.");
            String issue = r.getAt().atZone(java.time.ZoneOffset.UTC).toLocalDate().toString();
            AccBill bill = payables.createDraft(ac, vendorId, str(b.get("supplierRef")).isEmpty() ? o.getNumber() : str(b.get("supplierRef")), issue, due, "Goods received against " + o.getNumber(), lines);
            mongo.updateFirst(Query.query(org(c).and("_id").is(receiptId)), new Update().set("billId", bill.getId()), PrcReceipt.class);
            return Map.of("billId", bill.getId(), "created", true);
        } catch (AccException ex) {
            mongo.updateFirst(Query.query(org(c).and("_id").is(receiptId).and("billId").is("PENDING")), new Update().unset("billId"), PrcReceipt.class);
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(org(c).and("_id").is(receiptId).and("billId").is("PENDING")), new Update().unset("billId"), PrcReceipt.class);
            throw ex;
        }
    }

    /** Ordered against received against billed, per item, using the bills made from this order's receipts. */
    public Map<String, Object> match(OpsContext.Ctx c, String orderId) {
        PrcOrder o = mongo.findOne(Query.query(org(c).and("_id").is(orderId)), PrcOrder.class);
        if (o == null) throw OpsException.notFound("order");
        AccContext.Ctx ac;
        try { ac = accCtx.of(c.email()); } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        Map<String, BigDecimal> billedQty = new HashMap<>(), billedValue = new HashMap<>();
        List<Map<String, Object>> bills = new ArrayList<>();
        int missing = 0;
        for (PrcReceipt r : mongo.find(Query.query(org(c).and("orderId").is(orderId)), PrcReceipt.class)) {
            if (r.getBillId() == null || "PENDING".equals(r.getBillId())) continue;
            AccBill bill;
            try { bill = payables.billView(ac, r.getBillId()).bill(); } catch (AccException gone) { missing++; continue; }      // the draft was discarded
            if ("VOID".equals(bill.getStatus())) continue;
            bills.add(Map.of("billId", bill.getId(), "label", String.valueOf(bill.getLabel()), "status", bill.getStatus()));
            for (AccBill.Line l : bill.getLines()) { billedQty.merge(l.getDescription(), l.getQuantity(), BigDecimal::add); billedValue.merge(l.getDescription(), l.getQuantity().multiply(l.getUnitPrice()), BigDecimal::add); }
        }
        boolean allOk = true;
        List<Map<String, Object>> lines = new ArrayList<>();
        for (PrcOrder.Line l : o.getLines()) {
            String key = describe(c, l.getItemId());
            BigDecimal bq = billedQty.getOrDefault(key, BigDecimal.ZERO), bv = billedValue.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal bp = bq.signum() == 0 ? null : bv.divide(bq, 4, java.math.RoundingMode.HALF_UP);
            List<String> issues = new ArrayList<>();
            if (bq.compareTo(l.getReceived()) > 0) issues.add("BILLED_MORE_THAN_RECEIVED");
            if (bq.compareTo(l.getReceived()) < 0) issues.add(bq.signum() == 0 ? "NOT_BILLED" : "PART_BILLED");
            if (bp != null && bp.compareTo(l.getUnitPrice().setScale(4, java.math.RoundingMode.HALF_UP)) != 0) issues.add("PRICE_DIFFERS");
            if (l.getReceived().signum() == 0 && bq.signum() == 0) issues.clear();
            if (!issues.isEmpty()) allOk = false;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("item", key); m.put("ordered", l.getQuantity()); m.put("received", l.getReceived()); m.put("billed", bq);
            m.put("orderedPrice", l.getUnitPrice()); m.put("billedPrice", bp); m.put("issues", issues);
            lines.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", o.getNumber()); out.put("matched", allOk && bills.size() > 0); out.put("bills", bills); out.put("discardedDrafts", missing); out.put("lines", lines);
        return out;
    }
}
