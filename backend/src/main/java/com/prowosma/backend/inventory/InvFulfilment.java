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
import java.util.*;

/**
 * INV-001 scan, pick, pack, dispatch. A pick list holds stock (a reservation) when released, is picked by scanning (barcode, SKU, batch or serial number), packed, and dispatched.
 * Dispatch is the only step that moves stock: it consumes the reservation and issues in ONE write per line, and each line is flagged once issued, so a retry never issues twice.
 * Scanning accepts anything that types like a keyboard (USB/HID scanners) or the camera on the screen; this class only sees the scanned text.
 * Stock issued here is not also issued by any other module: an online order or a till sale issues its own stock when paid and is not routed through a pick list.
 */
@Service
public class InvFulfilment {
    static final String PICKS = "inv_picks";
    private final MongoTemplate mongo;
    private final OpsStore store;
    private final InventoryService inv;

    public InvFulfilment(MongoTemplate mongo, OpsStore store, InventoryService inv) { this.mongo = mongo; this.store = store; this.inv = inv; }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }

    // ───────────── scan lookup ─────────────
    /** What a scanned code is. One answer or an error: a code that could be two things (an item's barcode and another item's SKU, or a serial number of two items) is refused, never guessed. */
    public Map<String, Object> scan(OpsContext.Ctx c, String codeRaw, String warehouseId) {
        String code = str(codeRaw);
        if (code.isEmpty() || code.length() > 64) throw OpsException.invalid("INVALID_CODE", "Scan or type a code of up to 64 characters.");
        List<Map<String, Object>> hits = new ArrayList<>();
        for (InvItem it : mongo.find(Query.query(org(c).and("barcode").is(code)), InvItem.class)) hits.add(hit("ITEM_BARCODE", it, null));
        for (InvItem it : mongo.find(Query.query(org(c).and("sku").is(code.toUpperCase(Locale.ROOT))), InvItem.class)) if (hits.stream().noneMatch(h -> h.get("itemId").equals(it.getId()))) hits.add(hit("ITEM_SKU", it, null));
        Query lq = Query.query(org(c).and("lotNo").is(code).and("onHand").gt(BigDecimal.ZERO));
        if (warehouseId != null && !warehouseId.isBlank()) lq.addCriteria(Criteria.where("warehouseId").is(warehouseId));
        for (InvLot l : mongo.find(lq, InvLot.class)) {
            InvItem it = mongo.findOne(Query.query(org(c).and("_id").is(l.getItemId())), InvItem.class);
            if (it != null) { Map<String, Object> h = hit("SERIAL".equals(it.getTracking()) ? "SERIAL" : "BATCH", it, l.getLotNo()); h.put("warehouseId", l.getWarehouseId()); hits.add(h); }
        }
        if (hits.isEmpty()) throw OpsException.notFound("code " + code);
        if (hits.size() > 1) {
            Set<String> distinct = new HashSet<>(); for (Map<String, Object> h : hits) distinct.add(h.get("kind") + ":" + h.get("itemId") + ":" + h.get("warehouseId"));
            if (distinct.size() > 1) throw OpsException.conflict("AMBIGUOUS_CODE", "That code matches more than one thing (" + hits.size() + "). Scan another label or pick the item by hand.").with("matches", hits);
        }
        return hits.get(0);
    }

    private static Map<String, Object> hit(String kind, InvItem it, String lotNo) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("kind", kind); m.put("itemId", it.getId()); m.put("sku", it.getSku()); m.put("name", it.getName()); m.put("tracking", it.getTracking() == null ? "NONE" : it.getTracking()); m.put("lotNo", lotNo); m.put("warehouseId", null); return m;
    }

    // ───────────── pick lists ─────────────
    public List<Map<String, Object>> list(OpsContext.Ctx c, String status) {
        Criteria extra = status == null || status.isBlank() ? null : Criteria.where("status").is(status);
        return OpsStore.views(store.list(c, PICKS, extra, Sort.by(Sort.Direction.DESC, "createdAt"), 200));
    }

    public Map<String, Object> get(OpsContext.Ctx c, String id) { return OpsStore.view(store.get(c, PICKS, id, "pick list")); }

    public Map<String, Object> create(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String wh = str(b.get("warehouseId"));
        if (!mongo.exists(Query.query(org(c).and("_id").is(wh).and("active").is(true)), InvWarehouse.class)) throw OpsException.invalid("INVALID_WAREHOUSE", "Choose one of your active warehouses.");
        String ref = str(b.get("reference")); if (ref.length() > 80) throw OpsException.invalid("INVALID_REFERENCE", "A reference is at most 80 characters.");
        List<Map<String, Object>> raw = OpsStore.maps(b.get("lines"));
        if (raw.isEmpty() || raw.size() > 100) throw OpsException.invalid("LINES_REQUIRED", "Add 1 to 100 lines.");
        List<Document> lines = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Map<String, Object> m : raw) {
            String itemId = str(m.get("itemId"));
            InvItem it = mongo.findOne(Query.query(org(c).and("_id").is(itemId).and("active").is(true).and("kind").is("GOODS")), InvItem.class);
            if (it == null) throw OpsException.invalid("INVALID_ITEM", "A line names an item that isn't an active stocked item.");
            if (!seen.add(itemId)) throw OpsException.invalid("DUPLICATE_ITEM", "Each item once per pick list.");
            BigDecimal q = InventoryService.qty(m.get("quantity"), "The quantity", false);
            if ("SERIAL".equals(it.getTracking()) && q.stripTrailingZeros().scale() > 0) throw OpsException.invalid("INVALID_QUANTITY", "Serial-tracked items go out in whole units.");
            lines.add(new Document("lineId", UUID.randomUUID().toString()).append("itemId", itemId).append("sku", it.getSku()).append("tracking", it.getTracking() == null ? "NONE" : it.getTracking()).append("quantity", q.toPlainString()).append("picked", "0").append("scans", new ArrayList<Document>()).append("issued", false));
        }
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("number", String.format("PK-%06d", store.next(c, "pick"))).append("warehouseId", wh).append("reference", ref.isEmpty() ? null : ref)
                .append("status", "DRAFT").append("rev", 0).append("lines", lines).append("createdBy", c.email()).append("createdAt", new Date());
        mongo.insert(d, PICKS);
        store.audit(c, "inventory", "pick", d.getString("_id"), "CREATED", d.getString("number"));
        return OpsStore.view(d);
    }

    /** Holds the stock for every line (one reservation each); if one line can't be held the ones already held are let go again. */
    public Map<String, Object> release(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, PICKS, id, "pick list");
        if (!store.claim(c, PICKS, id, List.of("DRAFT"), new Update().set("status", "RELEASING"))) throw OpsException.conflict("WRONG_STATE", "Only a draft pick list can be released.");
        List<Document> held = new ArrayList<>();
        try {
            for (Document l : docs(d.get("lines"))) { inv.reserve(c, l.getString("itemId"), d.getString("warehouseId"), bd(l.get("quantity")), false); held.add(l); }
        } catch (RuntimeException e) {
            for (Document l : held) { try { inv.reserve(c, l.getString("itemId"), d.getString("warehouseId"), bd(l.get("quantity")), true); } catch (RuntimeException ignore) { /* left for a manager: the list stays DRAFT */ } }
            store.claim(c, PICKS, id, List.of("RELEASING"), new Update().set("status", "DRAFT"));
            throw e;
        }
        store.claim(c, PICKS, id, List.of("RELEASING"), new Update().set("status", "RELEASED").set("releasedBy", c.email()).set("releasedAt", new Date()));
        store.audit(c, "inventory", "pick", id, "RELEASED", null);
        return get(c, id);
    }

    /**
     * Records one scan against the pick list. A serial or batch scan names the unit; an item scan counts units of an untracked item (quantity defaults to 1).
     * The scan must belong to an open line, serials can only be scanned once, and the unit must really be in stock in this warehouse.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> pick(OpsContext.Ctx c, String id, String code, Object quantity) {
        c.requireManager();
        Document d = store.get(c, PICKS, id, "pick list");
        if (!List.of("RELEASED", "PICKING").contains(d.getString("status"))) throw OpsException.conflict("WRONG_STATE", "This pick list isn't open for picking.");
        Map<String, Object> what = scan(c, code, d.getString("warehouseId"));
        String kind = (String) what.get("kind"), itemId = (String) what.get("itemId"), lotNo = (String) what.get("lotNo");
        if (lotNo != null && !d.getString("warehouseId").equals(what.get("warehouseId"))) throw OpsException.conflict("WRONG_WAREHOUSE", "That unit is in another warehouse.");
        Document line = null; for (Document l : docs(d.get("lines"))) if (itemId.equals(l.getString("itemId"))) line = l;
        if (line == null) throw OpsException.conflict("NOT_ON_LIST", "That isn't on this pick list.");
        String tracking = line.getString("tracking");
        BigDecimal want = bd(line.get("quantity")), have = bd(line.get("picked"));
        BigDecimal q = quantity == null || str(quantity).isEmpty() ? BigDecimal.ONE : InventoryService.qty(quantity, "The quantity", false);
        if (tracking.equals("SERIAL")) { if (lotNo == null) throw OpsException.invalid("SERIAL_REQUIRED", "Scan the serial number of the unit, not the item."); q = BigDecimal.ONE; }
        else if (tracking.equals("BATCH")) { if (lotNo == null) throw OpsException.invalid("BATCH_REQUIRED", "Scan the batch label."); }
        else if (lotNo != null) throw OpsException.conflict("NOT_ON_LIST", "That isn't on this pick list.");
        if (have.add(q).compareTo(want) > 0) throw OpsException.conflict("TOO_MANY", "That would pick more than the " + want.stripTrailingZeros().toPlainString() + " asked for.");
        // The unit must be in stock now (and, for a batch, hold that much beyond what is already picked from it on this list).
        if (lotNo != null) {
            InvLot lot = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + itemId + ":" + d.getString("warehouseId") + ":" + lotNo)), InvLot.class);
            BigDecimal alreadyOnList = BigDecimal.ZERO; for (Document sc : docs(line.get("scans"))) if (lotNo.equals(sc.getString("lotNo"))) alreadyOnList = alreadyOnList.add(bd(sc.get("quantity")));
            if (tracking.equals("SERIAL") && alreadyOnList.signum() > 0) throw OpsException.conflict("ALREADY_SCANNED", "Serial number " + lotNo + " is already picked on this list.");
            if (lot == null || lot.getOnHand().subtract(alreadyOnList).compareTo(q) < 0) throw OpsException.conflict(tracking.equals("SERIAL") ? "SERIAL_NOT_IN_STOCK" : "INSUFFICIENT_STOCK", "Not enough of " + lotNo + " in this warehouse.");
        }
        String lineId = line.getString("lineId");
        Document scan = new Document("lotNo", lotNo).append("quantity", q.toPlainString()).append("by", c.email()).append("at", new Date());
        final BigDecimal add = q;
        if (!cas(c, d, ls -> { for (Document l : ls) if (lineId.equals(l.getString("lineId"))) { l.put("picked", bd(l.get("picked")).add(add).toPlainString()); ((List<Document>) l.get("scans")).add(scan); } }, new Update().set("status", "PICKING"), List.of("RELEASED", "PICKING")))
            throw OpsException.conflict("BUSY", "Someone else scanned on this list at the same moment. Scan again.");
        Document now = store.get(c, PICKS, id, "pick list");
        boolean all = true; for (Document l : docs(now.get("lines"))) if (bd(l.get("picked")).compareTo(bd(l.get("quantity"))) < 0) all = false;
        if (all) store.claim(c, PICKS, id, List.of("PICKING", "RELEASED"), new Update().set("status", "PICKED").set("pickedAt", new Date()));
        return get(c, id);
    }

    public Map<String, Object> pack(OpsContext.Ctx c, String id, Object packages, String note) {
        c.requireManager();
        int pk; try { pk = Integer.parseInt(str(packages)); } catch (NumberFormatException e) { pk = 0; }
        if (pk < 1 || pk > 500) throw OpsException.invalid("INVALID_PACKAGES", "Say how many packages (1 to 500).");
        String n = str(note); if (n.length() > 300) throw OpsException.invalid("INVALID_NOTE", "A note is at most 300 characters.");
        if (!store.claim(c, PICKS, id, List.of("PICKED"), new Update().set("status", "PACKED").set("packages", pk).set("packNote", n.isEmpty() ? null : n).set("packedBy", c.email()).set("packedAt", new Date()))) throw OpsException.conflict("WRONG_STATE", "Only a fully picked list can be packed.");
        store.audit(c, "inventory", "pick", id, "PACKED", pk + " package(s)");
        return get(c, id);
    }

    /** Issues every line from what was scanned. Safe to repeat: lines already issued are skipped, and the list only becomes DISPATCHED when all are. */
    public Map<String, Object> dispatch(OpsContext.Ctx c, String id, String carrier, String trackingRef) {
        c.requireManager();
        String car = str(carrier), trk = str(trackingRef);
        if (car.length() > 80 || trk.length() > 80) throw OpsException.invalid("INVALID_CARRIER", "The carrier and the tracking reference are at most 80 characters.");
        Document d = store.get(c, PICKS, id, "pick list");
        if (d.getString("status").equals("PACKED")) { if (!store.claim(c, PICKS, id, List.of("PACKED"), new Update().set("status", "DISPATCHING").set("carrier", car.isEmpty() ? null : car).set("trackingRef", trk.isEmpty() ? null : trk).set("dispatchedBy", c.email()))) throw OpsException.conflict("WRONG_STATE", "This list is already being dispatched."); }
        else if (!d.getString("status").equals("DISPATCHING")) throw OpsException.conflict("WRONG_STATE", "Only a packed list can be dispatched.");
        d = store.get(c, PICKS, id, "pick list");
        for (Document l : docs(d.get("lines"))) {
            if (Boolean.TRUE.equals(l.getBoolean("issued"))) continue;
            BigDecimal q = bd(l.get("quantity"));
            InventoryService.Lots lots = InventoryService.Lots.NONE;
            if (!"NONE".equals(l.getString("tracking"))) {
                if ("SERIAL".equals(l.getString("tracking"))) { List<String> sers = new ArrayList<>(); for (Document sc : docs(l.get("scans"))) sers.add(sc.getString("lotNo")); lots = new InventoryService.Lots(null, null, sers, false); }
                else if (docs(l.get("scans")).stream().map(sc -> sc.getString("lotNo")).distinct().count() > 1) { /* several batches: issue each batch for what was scanned from it */ }
                else lots = new InventoryService.Lots(docs(l.get("scans")).get(0).getString("lotNo"), null, List.of(), false);
            }
            // claim the line first so a second request can't issue it too; give the claim back if the issue fails
            Document fresh = store.get(c, PICKS, id, "pick list");
            Document cur = docs(fresh.get("lines")).stream().filter(x -> x.getString("lineId").equals(l.getString("lineId"))).findFirst().orElse(null);
            if (cur == null || Boolean.TRUE.equals(cur.getBoolean("issued")) || Boolean.TRUE.equals(cur.getBoolean("issuing"))) continue;
            if (!cas(c, fresh, ls -> { for (Document x : ls) if (x.getString("lineId").equals(l.getString("lineId"))) x.put("issuing", true); }, new Update(), List.of("DISPATCHING"))) continue;
            try {
                if ("BATCH".equals(l.getString("tracking")) && docs(l.get("scans")).stream().map(sc -> sc.getString("lotNo")).distinct().count() > 1) {
                    Map<String, BigDecimal> per = new LinkedHashMap<>(); for (Document sc : docs(l.get("scans"))) per.merge(sc.getString("lotNo"), bd(sc.get("quantity")), BigDecimal::add);
                    for (var e : per.entrySet()) inv.issueInternal(c, l.getString("itemId"), d.getString("warehouseId"), e.getValue(), new InventoryService.Lots(e.getKey(), null, List.of(), false), d.getString("number"), "Dispatch " + (d.getString("reference") == null ? "" : d.getString("reference")), null, e.getValue());
                } else inv.issueInternal(c, l.getString("itemId"), d.getString("warehouseId"), q, lots, d.getString("number"), "Dispatch " + (d.getString("reference") == null ? "" : d.getString("reference")), null, q);
            } catch (RuntimeException e) {
                mark(c, id, l.getString("lineId"), false, String.valueOf(e.getMessage()));
                throw e;
            }
            mark(c, id, l.getString("lineId"), true, null);
        }
        Document now = store.get(c, PICKS, id, "pick list");
        boolean all = docs(now.get("lines")).stream().allMatch(l -> Boolean.TRUE.equals(l.getBoolean("issued")));
        if (all) { store.claim(c, PICKS, id, List.of("DISPATCHING"), new Update().set("status", "DISPATCHED").set("dispatchedAt", new Date())); store.audit(c, "inventory", "pick", id, "DISPATCHED", d.getString("number")); }
        return get(c, id);
    }

    /** Lets the held stock go again. Not possible once any line has been issued. */
    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, PICKS, id, "pick list");
        String st = d.getString("status");
        if (!List.of("DRAFT", "RELEASED", "PICKING", "PICKED", "PACKED").contains(st)) throw OpsException.conflict("WRONG_STATE", "This pick list can't be cancelled now.");
        if (!store.claim(c, PICKS, id, List.of(st), new Update().set("status", "CANCELLING"))) throw OpsException.conflict("BUSY", "It changed while cancelling. Try again.");
        if (!st.equals("DRAFT")) for (Document l : docs(d.get("lines"))) inv.reserve(c, l.getString("itemId"), d.getString("warehouseId"), bd(l.get("quantity")), true);
        store.claim(c, PICKS, id, List.of("CANCELLING"), new Update().set("status", "CANCELLED").set("cancelledBy", c.email()).set("cancelledAt", new Date()));
        store.audit(c, "inventory", "pick", id, "CANCELLED", null);
        return get(c, id);
    }

    /** Changes the lines with a revision check (so two scans or two dispatches can't overwrite each other). Returns false when someone else changed the list first. */
    private boolean cas(OpsContext.Ctx c, Document d, java.util.function.Consumer<List<Document>> change, Update extra, Collection<String> statuses) {
        List<Document> lines = new ArrayList<>();
        for (Document l : docs(d.get("lines"))) { Document cp = new Document(l); cp.put("scans", new ArrayList<>(docs(l.get("scans")))); lines.add(cp); }
        change.accept(lines);
        int rev = d.getInteger("rev", 0);
        extra.set("lines", lines).set("rev", rev + 1).set("updatedAt", new Date());
        return mongo.updateFirst(Query.query(org(c).and("_id").is(d.getString("_id")).and("rev").is(rev).and("status").in(statuses)), extra, PICKS).getModifiedCount() == 1;
    }

    /** Records that a line has been issued (or that its issue failed). Never gives up: the stock has already moved. */
    private void mark(OpsContext.Ctx c, String id, String lineId, boolean issued, String error) {
        for (int i = 0; i < 20; i++) {
            Document d = store.get(c, PICKS, id, "pick list");
            Update u = new Update(); if (error != null) u.set("dispatchError", error); else u.unset("dispatchError");
            if (cas(c, d, ls -> { for (Document x : ls) if (x.getString("lineId").equals(lineId)) { x.put("issuing", false); if (issued) x.put("issued", true); } }, u, List.of("DISPATCHING"))) return;
        }
        throw OpsException.conflict("BUSY", "Could not record the dispatch of a line. Stock was issued; ask a manager to check the list.");
    }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object o) { return o == null ? List.of() : (List<Document>) o; }
}
