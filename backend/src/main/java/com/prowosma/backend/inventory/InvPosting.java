package com.prowosma.backend.inventory;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccJournals;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.core.JournalRules;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.*;

/**
 * INV-001: posts a finished month of stock movements to accounting as ONE balanced journal (kind INVENTORY), once per month.
 * Receipts: stock account debited, a stock clearing account credited (the supplier bill should be booked against that clearing account).
 * Issues: cost-of-goods account debited, stock account credited, at the average cost recorded on each movement.
 * Count adjustments: stock account against an adjustment account. Transfers between warehouses move no value, so they are not posted.
 * Movements made by a production order (consumption and finished goods) go to the work-in-progress account instead of cost of goods / clearing.
 * Months are UTC calendar months. Nothing is posted for a month that has not ended.
 */
@Service
public class InvPosting {
    static final String SETTINGS = "inv_settings", POSTINGS = "inv_postings", MFG_ORDERS = "mf_orders";
    static final List<String> KEYS = List.of("stockAccountId", "clearingAccountId", "cogsAccountId", "adjustmentAccountId", "wipAccountId", "conversionAccountId");
    private final MongoTemplate mongo;
    private final OpsStore store;
    private final AccContext accCtx;
    private final AccJournals journals;

    public InvPosting(MongoTemplate mongo, OpsStore store, AccContext accCtx, AccJournals journals) { this.mongo = mongo; this.store = store; this.accCtx = accCtx; this.journals = journals; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    public Map<String, Object> accounts(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : KEYS) m.put(k, d == null ? null : d.getString(k));
        return m;
    }

    public Map<String, Object> saveAccounts(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document d = new Document("_id", c.org()).append("organizationId", c.org()).append("updatedBy", c.email()).append("updatedAt", new Date());
        List<String> vals = new ArrayList<>();
        for (String k : KEYS) {
            String v = str(b.get(k));
            if (v.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid.");
            d.put(k, v.isEmpty() ? null : v);
            if (!v.isEmpty()) vals.add(v);
        }
        if (new HashSet<>(vals).size() != vals.size()) throw OpsException.invalid("SAME_ACCOUNT", "Each of the four accounts must be different.");
        mongo.save(d, SETTINGS);
        store.audit(c, "inventory", "posting", c.org(), "ACCOUNTS_SAVED", null);
        return accounts(c);
    }

    private static Map<String, BigDecimal> round(Map<String, BigDecimal> in) { Map<String, BigDecimal> out = new TreeMap<>(); in.forEach((k, v) -> out.put(k, v.setScale(2, RoundingMode.HALF_UP))); return out; }
    private static BigDecimal sum(Map<String, BigDecimal> m) { return m.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add); }

    /** The stock account for one movement: the warehouse's own account if it has one, else its item category's, else the default. */
    static String stockAccountFor(Map<String, String> overrides, String dflt, String warehouseId, String category) {
        String w = overrides.get("W:" + warehouseId);
        if (w != null) return w;
        String cat = category == null || category.isBlank() ? null : overrides.get("C:" + category.trim().toLowerCase(Locale.ROOT));
        return cat != null ? cat : dflt;
    }

    private Map<String, String> stockOverrides(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        Map<String, String> out = new HashMap<>();
        if (d != null && d.get("byCategory") instanceof Document bc) bc.forEach((k, v) -> out.put("C:" + k.toLowerCase(Locale.ROOT), String.valueOf(v)));
        if (d != null && d.get("byWarehouse") instanceof Document bw) bw.forEach((k, v) -> out.put("W:" + k, String.valueOf(v)));
        return out;
    }

    /** Own stock accounts for item categories and for warehouses. Anything not listed uses the default stock account. */
    public Map<String, Object> stockAccounts(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byCategory", d != null && d.get("byCategory") instanceof Document bc ? new LinkedHashMap<>(bc) : new LinkedHashMap<>());
        out.put("byWarehouse", d != null && d.get("byWarehouse") instanceof Document bw ? new LinkedHashMap<>(bw) : new LinkedHashMap<>());
        return out;
    }

    public Map<String, Object> saveStockAccounts(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document bc = new Document(), bw = new Document();
        Map<String, Object> cats = b.get("byCategory") instanceof Map<?, ?> m ? castMap(m) : Map.of(), whs = b.get("byWarehouse") instanceof Map<?, ?> m2 ? castMap(m2) : Map.of();
        if (cats.size() > 100 || whs.size() > 100) throw OpsException.invalid("TOO_MANY", "At most 100 categories and 100 warehouses can have their own account.");
        Set<String> knownWh = new HashSet<>();
        for (InvWarehouse w : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), InvWarehouse.class)) knownWh.add(w.getId());
        Map<String, Object> cur = new LinkedHashMap<>(accounts(c));
        for (var e : cats.entrySet()) {
            String k = str(e.getKey()), v = str(e.getValue());
            if (k.isEmpty() || k.length() > 80 || v.isEmpty() || v.length() > 80 || k.contains(".") || k.startsWith("$")) throw OpsException.invalid("INVALID_ACCOUNT", "Each category needs a name and an account.");
            bc.put(k, v);
        }
        for (var e : whs.entrySet()) {
            String k = str(e.getKey()), v = str(e.getValue());
            if (!knownWh.contains(k)) throw OpsException.invalid("UNKNOWN_WAREHOUSE", "A warehouse in the list isn't one of yours.");
            if (v.isEmpty() || v.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "Each warehouse needs an account.");
            bw.put(k, v);
        }
        for (Object v : bc.values()) if (v.equals(cur.get("clearingAccountId")) || v.equals(cur.get("cogsAccountId")) || v.equals(cur.get("adjustmentAccountId")) || v.equals(cur.get("wipAccountId")) || v.equals(cur.get("conversionAccountId"))) throw OpsException.invalid("SAME_ACCOUNT", "A stock account can't also be one of the other posting accounts.");
        for (Object v : bw.values()) if (v.equals(cur.get("clearingAccountId")) || v.equals(cur.get("cogsAccountId")) || v.equals(cur.get("adjustmentAccountId")) || v.equals(cur.get("wipAccountId")) || v.equals(cur.get("conversionAccountId"))) throw OpsException.invalid("SAME_ACCOUNT", "A stock account can't also be one of the other posting accounts.");
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new org.springframework.data.mongodb.core.query.Update().set("organizationId", c.org()).set("byCategory", bc).set("byWarehouse", bw), SETTINGS);
        store.audit(c, "inventory", "posting", c.org(), "STOCK_ACCOUNTS_SAVED", bc.size() + " categories, " + bw.size() + " warehouses");
        return stockAccounts(c);
    }
    @SuppressWarnings("unchecked") private static Map<String, Object> castMap(Map<?, ?> m) { return (Map<String, Object>) m; }

    /**
     * Reverses a posted month: a mirror entry is posted in accounting (dated today, or the date given, which must be in an open period), the month's record is kept as REVERSED, and the month can be posted again.
     * The movements themselves are not changed.
     */
    public Map<String, Object> reverse(OpsContext.Ctx c, String monthText, String dateText, String reason) {
        c.requireManager();
        YearMonth month;
        try { month = YearMonth.parse(str(monthText)); } catch (Exception e) { throw OpsException.invalid("INVALID_MONTH", "Use a month like 2026-03."); }
        String why = str(reason);
        if (why.length() < 5 || why.length() > 300) throw OpsException.invalid("REASON", "Say why the month is being reversed (5 to 300 characters).");
        String recordId = c.org() + ":" + month;
        Document rec = mongo.findOne(Query.query(Criteria.where("_id").is(recordId)), Document.class, POSTINGS);
        if (rec == null) throw new OpsException(org.springframework.http.HttpStatus.NOT_FOUND, "NOT_POSTED", "That month has not been posted.");
        String date = str(dateText).isEmpty() ? LocalDate.now(ZoneOffset.UTC).toString() : str(dateText);
        try {
            var rev = journals.reverseSystem(accCtx.of(c.email()), rec.getString("entryId"), date, "Reversal of stock movements " + month + ": " + why);
            Document archive = new Document(rec);
            archive.put("_id", recordId + ":reversed:" + rec.getString("entryId"));
            archive.put("reversed", true); archive.put("reversalEntryId", rev.getId()); archive.put("reversedBy", c.email()); archive.put("reversedAt", new Date()); archive.put("reversalReason", why);
            mongo.save(archive, POSTINGS);
            mongo.remove(Query.query(Criteria.where("_id").is(recordId)), POSTINGS);
            store.audit(c, "inventory", "posting", month.toString(), "REVERSED", why);
            return Map.of("month", month.toString(), "reversed", true, "reversalEntryId", rev.getId());
        } catch (AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
    }

    /** What has been posted, newest month first. */
    public List<Map<String, Object>> history(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "month")).limit(60), Document.class, POSTINGS)) out.add(OpsStore.view(d));
        return out;
    }

    private static BigDecimal dec(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }

    public Map<String, Object> post(OpsContext.Ctx c, String monthText) {
        c.requireManager();
        YearMonth month;
        try { month = YearMonth.parse(str(monthText)); } catch (Exception e) { throw OpsException.invalid("INVALID_MONTH", "Use a month like 2026-03."); }
        if (!month.atEndOfMonth().isBefore(LocalDate.now(ZoneOffset.UTC))) throw OpsException.conflict("MONTH_NOT_OVER", "Stock can only be posted for a month that has ended.");
        Map<String, Object> acc = accounts(c);
        String stock = (String) acc.get("stockAccountId"), clearing = (String) acc.get("clearingAccountId"), cogs = (String) acc.get("cogsAccountId"), adj = (String) acc.get("adjustmentAccountId");
        if (stock == null || clearing == null || cogs == null || adj == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the stock, stock clearing, cost of goods and stock adjustment accounts first.");
        String recordId = c.org() + ":" + month;
        long version = mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("month").is(month.toString()).and("reversed").is(true)), POSTINGS);
        Document done = mongo.findOne(Query.query(Criteria.where("_id").is(recordId)), Document.class, POSTINGS);
        if (done != null) return Map.of("month", month.toString(), "posted", false, "alreadyPosted", true, "entryId", String.valueOf(done.getString("entryId")));
        Instant from = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC), to = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        String wip = (String) acc.get("wipAccountId");
        java.util.Set<String> moNumbers = new HashSet<>();
        for (Document o : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), Document.class, MFG_ORDERS)) if (o.getString("number") != null) moNumbers.add(o.getString("number"));
        Map<String, String> categoryOf = new HashMap<>();
        for (InvItem it : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), InvItem.class)) categoryOf.put(it.getId(), it.getCategory() == null ? "" : it.getCategory().trim());
        Map<String, String> overrides = stockOverrides(c);
        // Amounts are kept per stock account, so a category or warehouse with its own stock account gets its own lines. The other side of each entry is the sum of the rounded stock amounts, so the journal always balances.
        Map<String, BigDecimal> recvBy = new TreeMap<>(), issBy = new TreeMap<>(), wipInBy = new TreeMap<>(), wipOutBy = new TreeMap<>(), gainBy = new TreeMap<>(), lossBy = new TreeMap<>(), assetBy = new TreeMap<>(), moveBy = new TreeMap<>();
        BigDecimal wipIn, wipOut, toAssets, received, issued, gain, loss; int count = 0;
        java.util.Set<String> poNumbers = new HashSet<>();
        for (Document o : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), Document.class, "prc_orders")) if (o.getString("number") != null) poNumbers.add(o.getString("number"));
        for (InvMovement m : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(from).lt(to)), InvMovement.class)) {
            if (m.getQuantity() == null || m.getUnitCost() == null) continue;
            BigDecimal v = m.getQuantity().multiply(m.getUnitCost());
            String sa = stockAccountFor(overrides, stock, m.getWarehouseId(), categoryOf.get(m.getItemId()));
            boolean production = m.getReference() != null && moNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Production");
            if (production && ("RECEIPT".equals(m.getType()) || "ISSUE".equals(m.getType()))) {
                if (wip == null) throw OpsException.conflict("WIP_ACCOUNT_MISSING", "Production movements exist in " + month + ". Choose the work-in-progress account first.");
                if ("ISSUE".equals(m.getType())) wipInBy.merge(sa, v.negate(), BigDecimal::add); else wipOutBy.merge(sa, v, BigDecimal::add);
                count++; continue;
            }
            boolean registered = m.getReference() != null && poNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Registered as ") && "ISSUE".equals(m.getType());
            boolean putBack = m.getReference() != null && poNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Put back: asset registration failed") && "RECEIPT".equals(m.getType());
            if (registered || putBack) { assetBy.merge(sa, v.negate().setScale(2, RoundingMode.HALF_UP), BigDecimal::add); count++; continue; }   // goods that became fixed assets are capitalised, not sold
            switch (m.getType()) {
                case "RECEIPT" -> { recvBy.merge(sa, v, BigDecimal::add); count++; }
                case "ISSUE" -> { issBy.merge(sa, v.negate(), BigDecimal::add); count++; }
                case "ADJUSTMENT" -> { if (v.signum() >= 0) gainBy.merge(sa, v, BigDecimal::add); else lossBy.merge(sa, v.negate(), BigDecimal::add); count++; }
                case "TRANSFER_OUT", "TRANSFER_IN" -> moveBy.merge(sa, v, BigDecimal::add);   // moves value between stock accounts only when the two warehouses (or categories) have different ones
                default -> { /* nothing else moves value */ }
            }
        }
        Map<String, BigDecimal> recv2 = round(recvBy), iss2 = round(issBy), wipIn2 = round(wipInBy), wipOut2 = round(wipOutBy), gain2 = round(gainBy), loss2 = round(lossBy), asset2 = round(assetBy), move2 = round(moveBy);
        received = sum(recv2); issued = sum(iss2); wipIn = sum(wipIn2); wipOut = sum(wipOut2); gain = sum(gain2); loss = sum(loss2); toAssets = sum(asset2);
        String label = "Stock movements " + month;
        List<JournalRules.LineIn> lines = new ArrayList<>();
        BigDecimal z = BigDecimal.ZERO;
        for (var e : recv2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), z, "Goods received"));
        if (received.signum() > 0) lines.add(new JournalRules.LineIn(clearing, z, received, "Goods received"));
        if (issued.signum() > 0) { lines.add(new JournalRules.LineIn(cogs, issued, z, "Goods issued")); for (var e : iss2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), z, e.getValue(), "Goods issued")); }
        if (wipIn.signum() > 0) { lines.add(new JournalRules.LineIn(wip, wipIn, z, "Materials into production")); for (var e : wipIn2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), z, e.getValue(), "Materials into production")); }
        if (wipOut.signum() > 0) { for (var e : wipOut2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), z, "Finished goods from production")); lines.add(new JournalRules.LineIn(wip, z, wipOut, "Finished goods from production")); }
        for (var e : gain2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), z, "Count gain"));
        if (gain.signum() > 0) lines.add(new JournalRules.LineIn(adj, z, gain, "Count gain"));
        if (loss.signum() > 0) { lines.add(new JournalRules.LineIn(adj, loss, z, "Count loss")); for (var e : loss2.entrySet()) if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), z, e.getValue(), "Count loss")); }
        BigDecimal net = sum(move2);
        if (net.signum() != 0) throw OpsException.conflict("TRANSFER_UNBALANCED", "Transfers in " + month + " don't net to zero between stock accounts (the two sides were costed differently). Nothing was posted.");
        for (var e : move2.entrySet()) { if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), z, "Transfer between stock accounts")); else if (e.getValue().signum() < 0) lines.add(new JournalRules.LineIn(e.getKey(), z, e.getValue().negate(), "Transfer between stock accounts")); }
        if (toAssets.signum() != 0) {
            Document ast = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, "ast_settings");
            String assetCost = ast == null ? null : ast.getString("costAccountId");
            if (assetCost == null) throw OpsException.conflict("ASSET_COST_ACCOUNT_MISSING", "Goods were registered as assets in " + month + ". Choose the asset cost account under the Depreciation tab first.");
            for (var e : asset2.entrySet()) { if (e.getValue().signum() > 0) lines.add(new JournalRules.LineIn(e.getKey(), z, e.getValue(), "Goods registered as assets")); else if (e.getValue().signum() < 0) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue().negate(), z, "Registration reversed")); }
            if (toAssets.signum() > 0) lines.add(new JournalRules.LineIn(assetCost, toAssets, z, "Goods registered as assets")); else lines.add(new JournalRules.LineIn(assetCost, z, toAssets.negate(), "Registration reversed"));
        }
        if (lines.isEmpty()) throw OpsException.conflict("NOTHING_TO_POST", "No stock value moved in " + month + ".");
        try {
            var e = journals.postSystem(accCtx.of(c.email()), "INVENTORY", month.atEndOfMonth().toString(), label, month.toString(), "inv-post:" + recordId + (version == 0 ? "" : ":v" + version), lines);
            mongo.save(new Document("_id", recordId).append("organizationId", c.org()).append("month", month.toString()).append("received", received.toPlainString()).append("issued", issued.toPlainString())
                    .append("wipIn", wipIn.toPlainString()).append("wipOut", wipOut.toPlainString()).append("countGain", gain.toPlainString()).append("countLoss", loss.toPlainString()).append("movements", count).append("entryId", e.getId()).append("entryLabel", e.getLabel())
                    .append("postedBy", c.email()).append("postedAt", new Date()), POSTINGS);
            store.audit(c, "inventory", "posting", month.toString(), "POSTED", count + " movement(s)");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("month", month.toString()); out.put("posted", true); out.put("alreadyPosted", false); out.put("entryId", e.getId()); out.put("received", received); out.put("issued", issued);
            out.put("wipIn", wipIn); out.put("wipOut", wipOut); out.put("countGain", gain); out.put("countLoss", loss); out.put("movements", count);
            return out;
        } catch (AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
    }
}
