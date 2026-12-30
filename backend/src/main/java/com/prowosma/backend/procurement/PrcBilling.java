package com.prowosma.backend.procurement;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccPayables;
import com.prowosma.backend.accounting.app.AccPeriods;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccBill;
import com.prowosma.backend.inventory.InvItem;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.FileStorageService;
import org.bson.Document;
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

    private final FileStorageService files;
    private final PrcBudgets budgets;

    public PrcBilling(MongoTemplate mongo, AccContext accCtx, AccPayables payables, AccPeriods periods, FileStorageService files, PrcBudgets budgets) { this.budgets = budgets; this.mongo = mongo; this.accCtx = accCtx; this.payables = payables; this.periods = periods; this.files = files; }

    // ── matching tolerance ───────────────────────────────────────
    static final String SETTINGS = "prc_settings";
    /** How far a bill may differ from what was ordered and received before the match flags it. Percent of the ordered price and of the received quantity, 0 to 20; the default is exact. */
    public Map<String, Object> settings(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        return Map.of("priceTolerancePct", pct(d, "priceTolerancePct"), "quantityTolerancePct", pct(d, "quantityTolerancePct"));
    }
    private static BigDecimal pct(Document d, String k) { Object v = d == null ? null : d.get(k); return v == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)); }
    public Map<String, Object> saveSettings(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        BigDecimal price = parsePct(b.get("priceTolerancePct"), "price"), qty = parsePct(b.get("quantityTolerancePct"), "quantity");
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("organizationId", c.org()).set("priceTolerancePct", price.toPlainString()).set("quantityTolerancePct", qty.toPlainString()).set("by", c.email()).set("at", new Date()), SETTINGS);
        return settings(c);
    }
    private static BigDecimal parsePct(Object o, String what) {
        try { BigDecimal v = new BigDecimal(str(o).isEmpty() ? "0" : str(o)); if (v.signum() < 0 || v.compareTo(BigDecimal.valueOf(20)) > 0) throw new NumberFormatException(); return v.setScale(2, java.math.RoundingMode.HALF_UP); }
        catch (NumberFormatException e) { throw OpsException.invalid("TOLERANCE", "The " + what + " tolerance is a percentage from 0 to 20."); }
    }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    public List<Map<String, Object>> receipts(OpsContext.Ctx c, String orderId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PrcReceipt r : mongo.find(Query.query(org(c).and("orderId").is(orderId)).with(org.springframework.data.domain.Sort.by("at")), PrcReceipt.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId()); m.put("at", r.getAt() == null ? null : r.getAt().toString()); m.put("by", r.getBy()); m.put("note", r.getNote());
            m.put("billId", "PENDING".equals(r.getBillId()) ? null : r.getBillId());
            m.put("invoiceName", r.getInvoiceFile() == null ? null : r.getInvoiceFile().get("name"));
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
            try { if ("INVOICE".equals(budgets.consumeOn(c))) { Map<String, BigDecimal> q = new HashMap<>(); for (PrcReceipt.Line l : r.getLines()) q.merge(l.getItemId(), l.getQuantity(), BigDecimal::add); budgets.consume(c, o, "bill:" + receiptId, q); } } catch (RuntimeException ignore) { /* the bill stands; the ledger shows what was used */ }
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
        Map<String, Object> tol = settings(c); BigDecimal priceTol = new BigDecimal(String.valueOf(tol.get("priceTolerancePct"))), qtyTol = new BigDecimal(String.valueOf(tol.get("quantityTolerancePct")));
        boolean allOk = true;
        List<Map<String, Object>> lines = new ArrayList<>();
        for (PrcOrder.Line l : o.getLines()) {
            String key = describe(c, l.getItemId());
            BigDecimal bq = billedQty.getOrDefault(key, BigDecimal.ZERO), bv = billedValue.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal bp = bq.signum() == 0 ? null : bv.divide(bq, 4, java.math.RoundingMode.HALF_UP);
            List<String> issues = new ArrayList<>();
            BigDecimal qtyGap = bq.subtract(l.getReceived()).abs(), qtyAllowed = l.getReceived().multiply(qtyTol).movePointLeft(2);
            boolean qtyWithin = qtyGap.signum() != 0 && bq.signum() != 0 && qtyGap.compareTo(qtyAllowed) <= 0;
            if (bq.compareTo(l.getReceived()) > 0 && !qtyWithin) issues.add("BILLED_MORE_THAN_RECEIVED");
            if (bq.compareTo(l.getReceived()) < 0 && !qtyWithin) issues.add(bq.signum() == 0 ? "NOT_BILLED" : "PART_BILLED");
            boolean priceWithin = false;
            if (bp != null && bp.compareTo(l.getUnitPrice().setScale(4, java.math.RoundingMode.HALF_UP)) != 0) {
                BigDecimal allowed = l.getUnitPrice().multiply(priceTol).movePointLeft(2).setScale(4, java.math.RoundingMode.HALF_UP);
                if (bp.subtract(l.getUnitPrice()).abs().compareTo(allowed) <= 0) priceWithin = true; else issues.add("PRICE_DIFFERS");
            }
            if (l.getReceived().signum() == 0 && bq.signum() == 0) issues.clear();
            if (!issues.isEmpty()) allOk = false;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("item", key); m.put("ordered", l.getQuantity()); m.put("received", l.getReceived()); m.put("billed", bq);
            m.put("orderedPrice", l.getUnitPrice()); m.put("billedPrice", bp); m.put("issues", issues); m.put("withinTolerance", qtyWithin || priceWithin);
            lines.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", o.getNumber()); out.put("tolerance", tol); out.put("matched", allOk && bills.size() > 0); out.put("bills", bills); out.put("discardedDrafts", missing); out.put("lines", lines);
        return out;
    }

    // ── paying a supplier bill from here ─────────────────────────
    /**
     * Records a payment against one of this order's supplier bills, through accounting (so accounting's rights, period locks and idempotency apply). It only
     * writes the payment in the books: no money is sent from here, no bank file is made. The order must be matched (within the tolerance) unless a manager
     * gives a reason. One client key makes a double click or a retry record the payment once.
     */
    public Map<String, Object> pay(OpsContext.Ctx c, String orderId, Map<String, Object> b) {
        c.requireManager();
        PrcOrder o = mongo.findOne(Query.query(org(c).and("_id").is(orderId)), PrcOrder.class);
        if (o == null) throw OpsException.notFound("order");
        String billId = str(b.get("billId")), key = str(b.get("clientKey")), bank = str(b.get("bankAccountId")), date = str(b.get("date")), reason = str(b.get("overrideReason"));
        if (billId.isEmpty() || bank.isEmpty() || date.isEmpty()) throw OpsException.invalid("CHOOSE_BILL_BANK_DATE", "Choose the bill, the bank account it is paid from and the payment date.");
        if (key.length() < 8 || key.length() > 60) throw OpsException.invalid("CLIENT_KEY", "A client key of 8 to 60 characters is needed so a repeat click records the payment once.");
        BigDecimal amount; try { amount = new BigDecimal(str(b.get("amount"))); } catch (NumberFormatException e) { throw OpsException.invalid("AMOUNT", "Enter the amount paid."); }
        if (amount.signum() <= 0) throw OpsException.invalid("AMOUNT", "The amount must be more than zero.");
        boolean ours = false;
        for (PrcReceipt r : mongo.find(Query.query(org(c).and("orderId").is(orderId)), PrcReceipt.class)) if (billId.equals(r.getBillId())) ours = true;
        if (!ours) throw OpsException.invalid("NOT_THIS_ORDER", "That bill wasn't made from this order's goods receipts.");
        boolean again = mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + key)), PAYMENTS);
        Map<String, Object> m = match(c, orderId); boolean overridden = false;
        if (!again && !Boolean.TRUE.equals(m.get("matched"))) {
            if (reason.length() < 5) throw OpsException.conflict("NOT_MATCHED", "This order doesn't match its receipts and bills yet (see the match). A manager can pay anyway with a reason of 5 or more characters.").with("match", m);
            overridden = true;
        }
        AccContext.Ctx ac;
        try {
            ac = accCtx.of(c.email());
            AccPayables.BillView v = payables.pay(ac, billId, date, amount, bank, str(b.get("reference")).isEmpty() ? o.getNumber() : str(b.get("reference")), "prc:" + c.org() + ":" + key);
            if (!again) mongo.save(new Document("_id", c.org() + ":" + key).append("organizationId", c.org()).append("orderId", orderId).append("billId", billId).append("amount", amount.toPlainString()).append("by", c.email()).append("overridden", overridden).append("reason", overridden ? reason : null).append("at", new Date()), PAYMENTS);
            return Map.of("billId", billId, "outstanding", v.outstanding(), "paid", v.paid(), "overridden", overridden, "note", "Recorded in the books. No money was sent from here.");
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
    }
    static final String PAYMENTS = "prc_payments";
    public List<Map<String, Object>> payments(OpsContext.Ctx c, String orderId) {
        c.requireManager(); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c).and("orderId").is(orderId)).with(org.springframework.data.domain.Sort.by("at")), Document.class, PAYMENTS)) { Map<String, Object> m = new LinkedHashMap<>(); for (String k : List.of("billId", "amount", "by", "overridden", "reason")) m.put(k, d.get(k)); m.put("at", d.get("at") == null ? null : ((Date) d.get("at")).toInstant().toString()); out.add(m); }
        return out;
    }

    // ── the supplier's own invoice file ──────────────────────────
    private static final Set<String> INVOICE_TYPES = Set.of(".pdf", ".png", ".jpg", ".jpeg");
    private static final long INVOICE_MAX = 10L * 1024 * 1024;
    /** Attaches the supplier's invoice (PDF or picture, up to 10 MB) to a goods receipt, so whoever reviews the draft bill can see what the supplier sent. Sending another replaces it. */
    public Map<String, Object> attachInvoice(OpsContext.Ctx c, String receiptId, org.springframework.web.multipart.MultipartFile file) {
        c.requireManager();
        PrcReceipt r = mongo.findOne(Query.query(org(c).and("_id").is(receiptId)), PrcReceipt.class);
        if (r == null) throw OpsException.notFound("receipt");
        if (file == null || file.isEmpty()) throw OpsException.invalid("NO_FILE", "Choose the invoice file.");
        if (file.getSize() > INVOICE_MAX) throw OpsException.invalid("TOO_BIG", "The invoice file is limited to 10 MB.");
        String original = file.getOriginalFilename() == null ? "invoice" : file.getOriginalFilename().replaceAll("[\\/\r\n]", "_");
        String ext = original.contains(".") ? original.substring(original.lastIndexOf('.')).toLowerCase(Locale.ROOT) : "";
        if (!INVOICE_TYPES.contains(ext)) throw OpsException.invalid("FILE_TYPE", "Attach a PDF, PNG or JPEG file.");
        String stored;
        try { stored = files.store(file); } catch (java.io.IOException e) { throw OpsException.invalid("FILE_REFUSED", e.getMessage()); }
        Document old = mongo.findOne(Query.query(org(c).and("_id").is(receiptId)), Document.class, "prc_receipts");
        Document prev = old == null ? null : (Document) old.get("invoiceFile");
        mongo.updateFirst(Query.query(org(c).and("_id").is(receiptId)), new Update().set("invoiceFile", new Document("stored", stored).append("name", original).append("size", file.getSize()).append("by", c.email()).append("at", new Date())), PrcReceipt.class);
        if (prev != null && prev.getString("stored") != null) { try { files.delete(prev.getString("stored")); } catch (Exception ignore) { } }
        return Map.of("name", original, "size", file.getSize());
    }
    public record InvoiceFile(String name, java.io.InputStream stream) { }
    public InvoiceFile invoice(OpsContext.Ctx c, String receiptId) {
        Document d = mongo.findOne(Query.query(org(c).and("_id").is(receiptId)), Document.class, "prc_receipts");
        if (d == null || d.get("invoiceFile") == null) throw OpsException.notFound("invoice file");
        Document f = (Document) d.get("invoiceFile");
        try { return new InvoiceFile(f.getString("name"), files.openStream(f.getString("stored"))); } catch (java.io.IOException e) { throw OpsException.notFound("invoice file"); }
    }
}
