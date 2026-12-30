package com.prowosma.backend.inventory;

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
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.*;

/**
 * INV-001 valuation policy. A company values stock by WEIGHTED_AVERAGE (the original method), FIFO or SPECIFIC identification (batch or serial items only), by default and per item category.
 * The method is stamped on each stock row; a row never changes method by itself. Changing it is a controlled migration: a proposal that names the accountant's approval, a DIFFERENT manager approves,
 * it is refused while any finished month of stock movements is unposted to accounting, and it converts row by row keeping each row's value, resumable if it stops half way.
 * Whether the method is acceptable is the auditors' and accountant's decision; this only records what was approved.
 */
@Service
public class InvValuation {
    static final String CHANGES = "inv_method_changes";
    static final Set<String> METHODS = Set.of("WEIGHTED_AVERAGE", "FIFO", "SPECIFIC");
    private final MongoTemplate mongo;
    private final OpsStore store;
    private final InventoryService inv;

    public InvValuation(MongoTemplate mongo, OpsStore store, InventoryService inv) { this.mongo = mongo; this.store = store; this.inv = inv; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }

    public Map<String, Object> policy(OpsContext.Ctx c) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, InventoryService.SETTINGS);
        Document v = d != null && d.get("valuation") instanceof Document x ? x : new Document();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("default", v.getString("default") == null ? "WEIGHTED_AVERAGE" : v.getString("default"));
        out.put("byCategory", v.get("byCategory") instanceof Document bc ? new LinkedHashMap<>(bc) : new LinkedHashMap<>());
        out.put("changes", OpsStore.views(store.list(c, CHANGES, null, Sort.by(Sort.Direction.DESC, "requestedAt"), 50)));
        return out;
    }

    private String policyFor(OpsContext.Ctx c, InvItem it) {
        Map<String, Object> p = policy(c);
        @SuppressWarnings("unchecked") Map<String, Object> bc = (Map<String, Object>) p.get("byCategory");
        String cat = it.getCategory() == null ? "" : it.getCategory().trim().toLowerCase(Locale.ROOT);
        return bc.get(cat) != null ? String.valueOf(bc.get(cat)) : String.valueOf(p.get("default"));
    }

    private List<InvItem> itemsInScope(OpsContext.Ctx c, String scope, String category) {
        List<InvItem> out = new ArrayList<>();
        for (InvItem it : mongo.find(Query.query(org(c).and("kind").is("GOODS")), InvItem.class)) {
            String cat = it.getCategory() == null ? "" : it.getCategory().trim().toLowerCase(Locale.ROOT);
            if (scope.equals("CATEGORY") ? cat.equals(category) : !hasOwnPolicy(c, cat)) out.add(it);
        }
        return out;
    }

    @SuppressWarnings("unchecked") private boolean hasOwnPolicy(OpsContext.Ctx c, String cat) { return !cat.isEmpty() && ((Map<String, Object>) policy(c).get("byCategory")).get(cat) != null; }

    /** Finished months that have stock movements but no posting to accounting. */
    private List<String> unpostedMonths(OpsContext.Ctx c) {
        YearMonth thisMonth = YearMonth.now(ZoneOffset.UTC);
        Instant before = thisMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        Set<String> months = new TreeSet<>();
        for (InvMovement m : mongo.find(Query.query(org(c).and("at").lt(before)), InvMovement.class)) months.add(YearMonth.from(m.getAt().atZone(ZoneOffset.UTC)).toString());
        List<String> out = new ArrayList<>();
        for (String mo : months) if (!mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + mo)), "inv_postings")) out.add(mo);
        return out;
    }

    public Map<String, Object> propose(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String scope = OpsStore.oneOf(b, "scope", Set.of("COMPANY", "CATEGORY"), "COMPANY");
        String to = str(b.get("toMethod")).toUpperCase(Locale.ROOT);
        if (!METHODS.contains(to)) throw OpsException.invalid("INVALID_METHOD", "The method is WEIGHTED_AVERAGE, FIFO or SPECIFIC.");
        String category = str(b.get("category")).toLowerCase(Locale.ROOT);
        if (scope.equals("CATEGORY") && (category.isEmpty() || category.length() > 60 || category.contains(".") || category.startsWith("$"))) throw OpsException.invalid("INVALID_CATEGORY", "Name the item category the change is for.");
        String reason = str(b.get("reason")), who = str(b.get("accountantName")), ref = str(b.get("approvalRef"));
        if (reason.length() < 10 || reason.length() > 400) throw OpsException.invalid("REASON_REQUIRED", "Say why the method is changing (10 to 400 characters).");
        if (who.length() < 3 || who.length() > 100 || ref.length() < 3 || ref.length() > 200) throw OpsException.invalid("APPROVAL_REQUIRED", "Record who in accounting or audit approved this method and the reference of their approval (minute, e-mail or memo).");
        if (mongo.exists(Query.query(org(c).and("status").in("PROPOSED", "APPROVED", "APPLYING")), CHANGES)) throw OpsException.conflict("CHANGE_OPEN", "Another method change is still open. Finish or cancel it first.");
        List<String> open = unpostedMonths(c);
        if (!open.isEmpty()) throw OpsException.conflict("MONTHS_UNPOSTED", "Post (or reverse) these finished months to accounting before changing the method: " + String.join(", ", open) + ".").with("months", open);
        List<InvItem> items = itemsInScope(c, scope, category);
        List<String> bad = new ArrayList<>();
        if (to.equals("SPECIFIC")) for (InvItem it : items) if ((it.getTracking() == null || it.getTracking().equals("NONE")) && mongo.exists(Query.query(org(c).and("itemId").is(it.getId())), InvStock.class)) bad.add(it.getSku());
        if (!bad.isEmpty()) throw OpsException.conflict("UNTRACKED_ITEMS", "Specific identification needs batch or serial numbers. These items in scope have none: " + String.join(", ", bad.subList(0, Math.min(10, bad.size()))) + ".").with("items", bad);
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("scope", scope).append("category", scope.equals("CATEGORY") ? category : null).append("toMethod", to)
                .append("reason", reason).append("accountantName", who).append("approvalRef", ref).append("status", "PROPOSED").append("requestedBy", c.email()).append("requestedAt", new Date());
        mongo.insert(d, CHANGES);
        store.audit(c, "inventory", "valuation", d.getString("_id"), "PROPOSED", to + " for " + scope + (scope.equals("CATEGORY") ? " " + category : ""));
        return OpsStore.view(d);
    }

    private Document change(OpsContext.Ctx c, String id) {
        Document d = mongo.findOne(Query.query(org(c).and("_id").is(id)), Document.class, CHANGES);
        if (d == null) throw OpsException.notFound("method change");
        return d;
    }

    public Map<String, Object> approve(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = change(c, id);
        if (c.email().equalsIgnoreCase(d.getString("requestedBy"))) throw OpsException.conflict("SECOND_PERSON", "A different manager must approve a valuation method change.");
        if (!store.claim(c, CHANGES, id, List.of("PROPOSED"), new Update().set("status", "APPROVED").set("approvedBy", c.email()).set("approvedAt", new Date()))) throw OpsException.conflict("WRONG_STATE", "This change isn't waiting for approval.");
        store.audit(c, "inventory", "valuation", id, "APPROVED", null);
        return OpsStore.view(change(c, id));
    }

    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        c.requireManager();
        change(c, id);
        if (!store.claim(c, CHANGES, id, List.of("PROPOSED", "APPROVED"), new Update().set("status", "CANCELLED").set("cancelledBy", c.email()).set("cancelledAt", new Date()))) throw OpsException.conflict("WRONG_STATE", "Only a change that hasn't started can be cancelled.");
        store.audit(c, "inventory", "valuation", id, "CANCELLED", null);
        return OpsStore.view(change(c, id));
    }

    /**
     * Applies an approved change: the new method becomes the policy (so new stock rows follow it), then every stock row in scope is converted in its own guarded write that keeps its value.
     * Stopping half way is safe: run it again, rows already converted are skipped.
     */
    public Map<String, Object> apply(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = change(c, id);
        if (!List.of("APPROVED", "APPLYING").contains(d.getString("status"))) throw OpsException.conflict("WRONG_STATE", "Only an approved change can be applied.");
        if (d.getString("status").equals("APPROVED") && !store.claim(c, CHANGES, id, List.of("APPROVED"), new Update().set("status", "APPLYING").set("applyStartedBy", c.email()).set("applyStartedAt", new Date()))) throw OpsException.conflict("WRONG_STATE", "This change is already being applied.");
        String to = d.getString("toMethod"), scope = d.getString("scope"), category = d.getString("category");
        String target = to.equals("WEIGHTED_AVERAGE") ? null : to;
        // The policy moves first so that stock rows created from now on follow the new method.
        Update pol = scope.equals("COMPANY") ? new Update().set("organizationId", c.org()).set("valuation.default", to) : new Update().set("organizationId", c.org()).set("valuation.byCategory." + category, to);
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), pol, InventoryService.SETTINGS);
        List<Document> rows = new ArrayList<>(); List<String> errors = new ArrayList<>();
        BigDecimal valueBefore = BigDecimal.ZERO, valueAfter = BigDecimal.ZERO, qtyTotal = BigDecimal.ZERO; int converted = 0;
        for (InvItem it : itemsInScope(c, scope, category)) {
            if (target != null && target.equals("SPECIFIC") && (it.getTracking() == null || it.getTracking().equals("NONE"))) { if (mongo.exists(Query.query(org(c).and("itemId").is(it.getId())), InvStock.class)) errors.add(it.getSku() + ": not tracked"); continue; }
            for (InvStock st : mongo.find(Query.query(org(c).and("itemId").is(it.getId())), InvStock.class)) {
                if (Objects.equals(st.getMethod(), target)) continue;
                try {
                    BigDecimal[] vals = new BigDecimal[2]; BigDecimal[] qty = new BigDecimal[1];
                    inv.mutate(new OpsContext.Ctx(c.org(), c.email(), c.module(), true), it.getId(), st.getWarehouseId(), row -> {
                        if (Objects.equals(row.getMethod(), target)) { vals[0] = null; return; }
                        vals[0] = row.getOnHand().multiply(row.getAvgCost()).setScale(2, RoundingMode.HALF_UP); qty[0] = row.getOnHand();
                        convert(c, it, row, target);
                        vals[1] = row.getOnHand().multiply(row.getAvgCost()).setScale(2, RoundingMode.HALF_UP);
                        if (vals[0].subtract(vals[1]).abs().compareTo(new BigDecimal("0.01")) > 0) throw OpsException.conflict("VALUE_CHANGED", "Converting " + it.getSku() + " would change its value.");
                    });
                    if (vals[0] != null) { converted++; valueBefore = valueBefore.add(vals[0]); valueAfter = valueAfter.add(vals[1]); qtyTotal = qtyTotal.add(qty[0]); rows.add(new Document("itemId", it.getId()).append("sku", it.getSku()).append("warehouseId", st.getWarehouseId()).append("quantity", qty[0].toPlainString()).append("valueBefore", vals[0].toPlainString()).append("valueAfter", vals[1].toPlainString())); }
                } catch (OpsException e) { errors.add(it.getSku() + ": " + e.getMessage()); }
            }
        }
        Update u = new Update().push("rows").each(rows).set("lastRunAt", new Date()).inc("converted", converted).set("errors", errors);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), u, CHANGES);
        if (errors.isEmpty()) {
            Document now = change(c, id);
            BigDecimal vb = BigDecimal.ZERO, va = BigDecimal.ZERO, qt = BigDecimal.ZERO;
            for (Object r : (List<?>) now.get("rows")) { Document rd = (Document) r; vb = vb.add(bd(rd.get("valueBefore"))); va = va.add(bd(rd.get("valueAfter"))); qt = qt.add(bd(rd.get("quantity"))); }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "APPLIED").set("appliedAt", new Date()).set("appliedBy", c.email()).set("totalQuantity", qt.toPlainString()).set("valueBefore", vb.toPlainString()).set("valueAfter", va.toPlainString()), CHANGES);
            store.audit(c, "inventory", "valuation", id, "APPLIED", now.getInteger("converted", 0) + " row(s)");
        } else store.audit(c, "inventory", "valuation", id, "APPLY_INCOMPLETE", errors.size() + " row(s) need attention");
        return OpsStore.view(change(c, id));
    }

    /** Rebuilds the layers of one row for the new method, keeping its quantity and value. */
    private void convert(OpsContext.Ctx c, InvItem it, InvStock row, String target) {
        String from = row.getMethod();
        if (target == null) { row.setLayers(new ArrayList<>()); row.setMethod(null); return; }
        if (from == null) {
            List<InvStock.Layer> layers = new ArrayList<>();
            String tr = it.getTracking() == null ? "NONE" : it.getTracking();
            BigDecimal rest = row.getOnHand();
            if (!tr.equals("NONE")) {
                for (InvLot l : mongo.find(Query.query(org(c).and("itemId").is(it.getId()).and("warehouseId").is(row.getWarehouseId()).and("onHand").gt(BigDecimal.ZERO)), InvLot.class)) {
                    InvStock.Layer ly = new InvStock.Layer(); ly.setId(UUID.randomUUID().toString()); ly.setLotNo(l.getLotNo()); ly.setRef("MIGRATION"); ly.setQty(l.getOnHand()); ly.setUnitCost(row.getAvgCost()); ly.setAt(l.getReceivedAt() == null ? Instant.EPOCH : l.getReceivedAt());
                    layers.add(ly); rest = rest.subtract(l.getOnHand());
                }
                if (rest.signum() != 0) throw OpsException.conflict("LAYERS_OUT_OF_SYNC", it.getSku() + ": its batches don't add up to its stock.");
            } else if (rest.signum() > 0) {
                InvStock.Layer ly = new InvStock.Layer(); ly.setId(UUID.randomUUID().toString()); ly.setRef("MIGRATION"); ly.setQty(rest); ly.setUnitCost(row.getAvgCost()); ly.setAt(Instant.EPOCH); layers.add(ly);
            }
            row.setLayers(layers); row.setMethod(target);
            return;
        }
        // FIFO <-> SPECIFIC: the layers stay; specific identification needs a lot on every layer
        if (target.equals("SPECIFIC")) for (InvStock.Layer l : row.getLayers()) if (l.getLotNo() == null) throw OpsException.conflict("LAYERS_WITHOUT_LOT", it.getSku() + ": a cost layer has no batch or serial number.");
        row.setMethod(target);
    }
}
