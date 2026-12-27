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
        Document done = mongo.findOne(Query.query(Criteria.where("_id").is(recordId)), Document.class, POSTINGS);
        if (done != null) return Map.of("month", month.toString(), "posted", false, "alreadyPosted", true, "entryId", String.valueOf(done.getString("entryId")));
        Instant from = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC), to = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        String wip = (String) acc.get("wipAccountId");
        java.util.Set<String> moNumbers = new HashSet<>();
        for (Document o : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), Document.class, MFG_ORDERS)) if (o.getString("number") != null) moNumbers.add(o.getString("number"));
        BigDecimal wipIn = BigDecimal.ZERO, wipOut = BigDecimal.ZERO, toAssets = BigDecimal.ZERO;
        java.util.Set<String> poNumbers = new HashSet<>();
        for (Document o : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), Document.class, "prc_orders")) if (o.getString("number") != null) poNumbers.add(o.getString("number"));
        BigDecimal received = BigDecimal.ZERO, issued = BigDecimal.ZERO, gain = BigDecimal.ZERO, loss = BigDecimal.ZERO; int count = 0;
        for (InvMovement m : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(from).lt(to)), InvMovement.class)) {
            if (m.getQuantity() == null || m.getUnitCost() == null) continue;
            BigDecimal v = m.getQuantity().multiply(m.getUnitCost());
            boolean production = m.getReference() != null && moNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Production");
            if (production && ("RECEIPT".equals(m.getType()) || "ISSUE".equals(m.getType()))) {
                if (wip == null) throw OpsException.conflict("WIP_ACCOUNT_MISSING", "Production movements exist in " + month + ". Choose the work-in-progress account first.");
                if ("ISSUE".equals(m.getType())) wipIn = wipIn.add(v.negate()); else wipOut = wipOut.add(v);
                count++; continue;
            }
            boolean registered = m.getReference() != null && poNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Registered as ") && "ISSUE".equals(m.getType());
            boolean putBack = m.getReference() != null && poNumbers.contains(m.getReference()) && m.getNote() != null && m.getNote().startsWith("Put back: asset registration failed") && "RECEIPT".equals(m.getType());
            if (registered || putBack) { toAssets = toAssets.add(v.negate().setScale(2, RoundingMode.HALF_UP)); count++; continue; }   // goods that became fixed assets are capitalised, not sold
            switch (m.getType()) {
                case "RECEIPT" -> { received = received.add(v); count++; }
                case "ISSUE" -> { issued = issued.add(v.negate()); count++; }
                case "ADJUSTMENT" -> { if (v.signum() >= 0) gain = gain.add(v); else loss = loss.add(v.negate()); count++; }
                default -> { /* transfers move no value */ }
            }
        }
        received = received.setScale(2, RoundingMode.HALF_UP); issued = issued.setScale(2, RoundingMode.HALF_UP); gain = gain.setScale(2, RoundingMode.HALF_UP); loss = loss.setScale(2, RoundingMode.HALF_UP);
        String label = "Stock movements " + month;
        List<JournalRules.LineIn> lines = new ArrayList<>();
        BigDecimal z = BigDecimal.ZERO;
        if (received.signum() > 0) { lines.add(new JournalRules.LineIn(stock, received, z, "Goods received")); lines.add(new JournalRules.LineIn(clearing, z, received, "Goods received")); }
        if (issued.signum() > 0) { lines.add(new JournalRules.LineIn(cogs, issued, z, "Goods issued")); lines.add(new JournalRules.LineIn(stock, z, issued, "Goods issued")); }
        wipIn = wipIn.setScale(2, RoundingMode.HALF_UP); wipOut = wipOut.setScale(2, RoundingMode.HALF_UP);
        if (wipIn.signum() > 0) { lines.add(new JournalRules.LineIn(wip, wipIn, z, "Materials into production")); lines.add(new JournalRules.LineIn(stock, z, wipIn, "Materials into production")); }
        if (wipOut.signum() > 0) { lines.add(new JournalRules.LineIn(stock, wipOut, z, "Finished goods from production")); lines.add(new JournalRules.LineIn(wip, z, wipOut, "Finished goods from production")); }
        if (gain.signum() > 0) { lines.add(new JournalRules.LineIn(stock, gain, z, "Count gain")); lines.add(new JournalRules.LineIn(adj, z, gain, "Count gain")); }
        if (loss.signum() > 0) { lines.add(new JournalRules.LineIn(adj, loss, z, "Count loss")); lines.add(new JournalRules.LineIn(stock, z, loss, "Count loss")); }
        toAssets = toAssets.setScale(2, RoundingMode.HALF_UP);
        if (toAssets.signum() != 0) {
            Document ast = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, "ast_settings");
            String assetCost = ast == null ? null : ast.getString("costAccountId");
            if (assetCost == null) throw OpsException.conflict("ASSET_COST_ACCOUNT_MISSING", "Goods were registered as assets in " + month + ". Choose the asset cost account under the Depreciation tab first.");
            if (toAssets.signum() > 0) { lines.add(new JournalRules.LineIn(assetCost, toAssets, z, "Goods registered as assets")); lines.add(new JournalRules.LineIn(stock, z, toAssets, "Goods registered as assets")); }
            else { lines.add(new JournalRules.LineIn(stock, toAssets.negate(), z, "Registration reversed")); lines.add(new JournalRules.LineIn(assetCost, z, toAssets.negate(), "Registration reversed")); }
        }
        if (lines.isEmpty()) throw OpsException.conflict("NOTHING_TO_POST", "No stock value moved in " + month + ".");
        try {
            var e = journals.postSystem(accCtx.of(c.email()), "INVENTORY", month.atEndOfMonth().toString(), label, month.toString(), "inv-post:" + recordId, lines);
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
