package com.prowosma.backend.mfg;

import com.prowosma.backend.inventory.InventoryService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * MFG-010 subcontracting beyond the send-out and receive-back steps: the purchase order has to be a real, approved one for that supplier,
 * materials the supplier works on are moved to a stock location held in the supplier's name (so Inventory shows exactly what is out there),
 * and the order's charges, materials, returns and scrap are reconciled in one view. Nothing here posts to accounting by itself: material movements are ordinary
 * inventory movements, and the supplier's charge reaches the books through the order's conversion cost and the Procurement bill.
 */
@Service
public class MfgSubcontract {
    static final String MATS = "mfg_sub_materials";
    private final OpsStore store; private final MongoTemplate mongo; private final InventoryService inventory;
    public MfgSubcontract(OpsStore store, InventoryService inventory) { this.store = store; this.mongo = store.mongo(); this.inventory = inventory; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    /** The purchase order a send-out names must exist, be past approval and belong to the vendor of the operation. */
    Document checkPo(OpsContext.Ctx c, String poNumber, String vendor) {
        if (poNumber == null || poNumber.isEmpty()) return null;
        Document po = mongo.findOne(Query.query(org(c).and("number").is(poNumber)), Document.class, "prc_orders");
        if (po == null) throw OpsException.invalid("UNKNOWN_PO", "No purchase order with that number in Procurement.");
        if (!Set.of("APPROVED", "PARTIALLY_RECEIVED", "RECEIVED").contains(po.getString("status"))) throw OpsException.conflict("PO_NOT_APPROVED", "That purchase order isn't approved yet (it is " + po.getString("status") + ").");
        if (po.getString("supplierId") != null) {
            Document sup = mongo.findOne(Query.query(org(c).and("_id").is(po.getString("supplierId"))), Document.class, "prc_suppliers");
            if (sup != null && vendor != null && !vendor.trim().equalsIgnoreCase(String.valueOf(sup.getString("name")).trim())) throw OpsException.conflict("PO_SUPPLIER_MISMATCH", "That purchase order is for " + sup.getString("name") + ", not " + vendor + ".");
        }
        return po;
    }

    /** What every subcontract operation naming this purchase order has been charged so far. */
    BigDecimal chargedAgainst(OpsContext.Ctx c, String poNumber) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Document d : store.list(c, MfgService.MOS, Criteria.where("workOrders.poNumber").is(poNumber), null, 1000))
            for (Document w : docs(d.get("workOrders"))) if (poNumber.equals(w.getString("poNumber"))) sum = sum.add(bd(w.get("subcontractCost")));
        return sum;
    }

    /** Refuses a charge that takes the supplier's total past what the purchase order allows, unless a manager says why. */
    void checkCharge(OpsContext.Ctx c, Document w, BigDecimal charge, String reason) {
        String po = w.getString("poNumber");
        if (po == null || charge.signum() <= 0) return;
        Document p = mongo.findOne(Query.query(org(c).and("number").is(po)), Document.class, "prc_orders");
        if (p == null || p.get("total") == null) return;
        BigDecimal limit = bd(p.get("total")), after = chargedAgainst(c, po).add(charge);
        if (after.compareTo(limit) > 0) {
            if (reason == null || reason.trim().length() < 5) throw OpsException.conflict("OVER_PO", "Charges of " + after.setScale(2, RoundingMode.HALF_UP).toPlainString() + " would pass the purchase order total of " + limit.setScale(2, RoundingMode.HALF_UP).toPlainString() + ". Amend the purchase order, or say why in overPoReason.").with("poTotal", limit).with("charged", after);
            w.put("overPoReason", reason.trim());
        }
    }

    /** Material still at the supplier for one operation, by item. */
    Map<String, BigDecimal> outstanding(OpsContext.Ctx c, String orderId, int seq) {
        Map<String, BigDecimal> m = new TreeMap<>();
        for (Document e : mongo.find(Query.query(org(c).and("orderId").is(orderId).and("seq").is(seq)), Document.class, MATS)) {
            BigDecimal q = bd(e.get("quantity"));
            m.merge(e.getString("itemId"), "ISSUE".equals(e.getString("type")) ? q : q.negate(), BigDecimal::add);
        }
        m.values().removeIf(v -> v.signum() == 0);
        return m;
    }

    boolean anyOutstanding(OpsContext.Ctx c, String orderId, int seq) { return outstanding(c, orderId, seq).values().stream().anyMatch(v -> v.signum() > 0); }

    private String locationFor(OpsContext.Ctx c, String vendor) {
        String code = "SUB-" + vendor.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("^-|-$", "");
        if (code.length() > 40) code = code.substring(0, 40);
        Document w = mongo.findOne(Query.query(org(c).and("code").is(code)), Document.class, "inv_warehouses");
        if (w != null) return w.getString("_id");
        Map<String, Object> made = inventory.saveWarehouse(c, null, Map.of("code", code, "name", "Held by " + vendor));
        return String.valueOf(made.get("id"));
    }

    public Map<String, Object> material(OpsContext.Ctx c, String orderId, int seq, String type, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, MfgService.MOS, orderId, "production order");
        if (!Set.of("RELEASED", "IN_PROGRESS").contains(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "The order isn't released, or is already closed.");
        Document w = docs(d.get("workOrders")).stream().filter(x -> x.getInteger("seq") == seq).findFirst().orElseThrow(() -> OpsException.notFound("operation"));
        if (!Boolean.TRUE.equals(w.getBoolean("subcontract"))) throw OpsException.conflict("NOT_SUBCONTRACT", "That operation is done in house.");
        if ("DONE".equals(w.getString("status"))) throw OpsException.conflict("WRONG_STATE", "That operation is finished.");
        String itemId = str(b.get("itemId"));
        BigDecimal qty = num(b.get("quantity"), "Quantity", 3, false, true);
        String vendor = w.getString("vendor"), loc = locationFor(c, vendor), note = text(b, "note", 200, false);
        String ref = "SUBCON " + d.getString("number") + "/" + seq;
        BigDecimal unitCost, here = outstanding(c, orderId, seq).getOrDefault(itemId, BigDecimal.ZERO);
        switch (type) {
            case "ISSUE" -> {
                String from = str(b.get("fromWarehouseId"));
                if (from.isEmpty()) throw OpsException.invalid("WAREHOUSE_REQUIRED", "Say which warehouse the material comes from.");
                unitCost = bd(inventory.transfer(c, itemId, from, loc, qty, ref + " material out to " + vendor).get("unitCost"));
            }
            case "RETURN" -> {
                String to = str(b.get("toWarehouseId"));
                if (to.isEmpty()) throw OpsException.invalid("WAREHOUSE_REQUIRED", "Say which warehouse it goes back to.");
                if (qty.compareTo(here) > 0) throw OpsException.invalid("MORE_THAN_OUT", "Only " + here.stripTrailingZeros().toPlainString() + " of that is at the supplier for this operation.");
                unitCost = bd(inventory.transfer(c, itemId, loc, to, qty, ref + " material back from " + vendor).get("unitCost"));
            }
            case "SCRAP" -> {
                if (qty.compareTo(here) > 0) throw OpsException.invalid("MORE_THAN_OUT", "Only " + here.stripTrailingZeros().toPlainString() + " of that is at the supplier for this operation.");
                if (str(b.get("reason")).length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Say what was scrapped and why (5+ characters).");
                String scrapRef = ref + " scrap";
                inventory.issue(c, itemId, loc, qty, scrapRef, str(b.get("reason")));
                BigDecimal value = BigDecimal.ZERO, got = BigDecimal.ZERO;      // the cost slices the stock ledger took out, whichever valuation method applies
                for (Document mv : mongo.find(Query.query(org(c).and("itemId").is(itemId).and("warehouseId").is(loc).and("reference").is(scrapRef)), Document.class, "inv_movements")) { BigDecimal q = bd(mv.get("quantity")).abs(); value = value.add(q.multiply(bd(mv.get("unitCost")))); got = got.add(q); }
                unitCost = got.signum() == 0 ? BigDecimal.ZERO : value.divide(got, 6, RoundingMode.HALF_UP);
            }
            default -> throw OpsException.invalid("INVALID_TYPE", "Issue, return or scrap.");
        }
        Document e = new Document("orderId", orderId).append("seq", seq).append("vendor", vendor).append("itemId", itemId).append("type", type).append("quantity", dec(qty)).append("unitCost", dec(unitCost)).append("value", dec(unitCost.multiply(qty).setScale(2, RoundingMode.HALF_UP))).append("by", c.email()).append("reason", str(b.get("reason")).isEmpty() ? null : str(b.get("reason"))).append("note", note);
        store.insert(c, MATS, e);
        store.audit(c, "manufacturing", "order", orderId, "SUBCON_MATERIAL_" + type, vendor + " " + qty.toPlainString());
        return reconciliation(c, orderId, seq);
    }

    /** One view of an operation sent to a supplier: what went out, what came back, what was scrapped, what is still there, the charges and the purchase order. */
    public Map<String, Object> reconciliation(OpsContext.Ctx c, String orderId, int seq) {
        Document d = store.get(c, MfgService.MOS, orderId, "production order");
        Document w = docs(d.get("workOrders")).stream().filter(x -> x.getInteger("seq") == seq).findFirst().orElseThrow(() -> OpsException.notFound("operation"));
        if (!Boolean.TRUE.equals(w.getBoolean("subcontract"))) throw OpsException.conflict("NOT_SUBCONTRACT", "That operation is done in house.");
        Map<String, Map<String, BigDecimal>> items = new TreeMap<>(); BigDecimal issuedV = BigDecimal.ZERO, returnedV = BigDecimal.ZERO, scrapV = BigDecimal.ZERO;
        for (Document e : mongo.find(Query.query(org(c).and("orderId").is(orderId).and("seq").is(seq)).with(Sort.by("createdAt")), Document.class, MATS)) {
            Map<String, BigDecimal> r = items.computeIfAbsent(e.getString("itemId"), k -> new LinkedHashMap<>(Map.of("issued", BigDecimal.ZERO, "returned", BigDecimal.ZERO, "scrapped", BigDecimal.ZERO)));
            BigDecimal q = bd(e.get("quantity")), v = bd(e.get("value"));
            switch (e.getString("type")) { case "ISSUE" -> { r.merge("issued", q, BigDecimal::add); issuedV = issuedV.add(v); } case "RETURN" -> { r.merge("returned", q, BigDecimal::add); returnedV = returnedV.add(v); } default -> { r.merge("scrapped", q, BigDecimal::add); scrapV = scrapV.add(v); } }
        }
        List<Map<String, Object>> lines = new ArrayList<>(); boolean open = false;
        for (var en : items.entrySet()) { Map<String, Object> m = new LinkedHashMap<>(); BigDecimal out = en.getValue().get("issued").subtract(en.getValue().get("returned")).subtract(en.getValue().get("scrapped")); m.put("itemId", en.getKey()); m.putAll(en.getValue()); m.put("atSupplier", out); open |= out.signum() != 0; lines.add(m); }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("order", d.getString("number")); r.put("seq", seq); r.put("operation", w.getString("name")); r.put("vendor", w.getString("vendor")); r.put("status", w.getString("status"));
        r.put("quantitySent", bd(w.get("sentQty"))); r.put("quantityBack", bd(w.get("receivedQty"))); r.put("shortBy", bd(w.get("shortBy"))); r.put("materials", lines);
        r.put("materialValueOut", issuedV); r.put("materialValueBack", returnedV); r.put("materialValueScrapped", scrapV); r.put("materialValueAtSupplier", issuedV.subtract(returnedV).subtract(scrapV));
        r.put("charges", bd(w.get("subcontractCost")));
        String po = w.getString("poNumber"); r.put("poNumber", po);
        if (po != null) {
            Document p = mongo.findOne(Query.query(org(c).and("number").is(po)), Document.class, "prc_orders");
            if (p != null && p.get("total") != null) { BigDecimal total = bd(p.get("total")), all = chargedAgainst(c, po); r.put("poTotal", total); r.put("chargedOnAllOrders", all); r.put("poRemaining", total.subtract(all)); r.put("overPoReason", w.getString("overPoReason")); }
        }
        r.put("settled", "DONE".equals(w.getString("status")) && !open);
        return r;
    }
}
