package com.prowosma.backend.inventory;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Items, warehouses and stock. Stock changes only through movements (an append-only ledger), each applied to the stock row with an optimistic version check and retried, so two people
 * can't both take the last unit. Cost is the weighted average per item and warehouse. Quantities have at most 3 decimals, costs at most 4.
 * Not connected to accounting yet: nothing is posted to the ledger when stock moves (recorded as a known limit).
 */
@Service
public class InventoryService {
    static final int QTY_SCALE = 3, COST_SCALE = 4;
    static final Set<String> KINDS = Set.of("GOODS", "SERVICE");
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,39}$");

    private final MongoTemplate mongo;

    public InventoryService(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    public static BigDecimal qty(Object v, String what, boolean allowZero) {
        BigDecimal q;
        try { q = new BigDecimal(str(v)); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_QUANTITY", what + " must be a number."); }
        if (q.scale() > QTY_SCALE || q.compareTo(new BigDecimal("1000000000")) > 0 || q.signum() < 0 || (!allowZero && q.signum() == 0)) throw OpsException.invalid("INVALID_QUANTITY", what + " must be " + (allowZero ? "zero or more" : "more than zero") + ", with at most 3 decimals.");
        return q;
    }

    public static BigDecimal cost(Object v, String what) {
        BigDecimal q;
        try { q = new BigDecimal(str(v)); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_COST", what + " must be a number."); }
        if (q.scale() > COST_SCALE || q.signum() < 0 || q.compareTo(new BigDecimal("1000000000")) > 0) throw OpsException.invalid("INVALID_COST", what + " must be zero or more, with at most 4 decimals.");
        return q;
    }

    // ───────────── items ─────────────
    private Map<String, Object> itemView(InvItem i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId()); m.put("sku", i.getSku()); m.put("name", i.getName()); m.put("barcode", i.getBarcode()); m.put("category", i.getCategory()); m.put("uom", i.getUom()); m.put("kind", i.getKind());
        m.put("tracking", i.getTracking() == null ? "NONE" : i.getTracking()); m.put("expiryRequired", i.isExpiryRequired()); m.put("reorderLevel", i.getReorderLevel()); m.put("reorderQuantity", i.getReorderQuantity()); m.put("active", i.isActive());
        return m;
    }

    public List<Map<String, Object>> items(OpsContext.Ctx c, String q, boolean includeInactive) {
        Query query = Query.query(org(c));
        if (!includeInactive) query.addCriteria(Criteria.where("active").is(true));
        String s = str(q);
        if (!s.isEmpty()) { String rx = Pattern.quote(s); query.addCriteria(new Criteria().orOperator(Criteria.where("sku").regex(rx, "i"), Criteria.where("name").regex(rx, "i"), Criteria.where("barcode").is(s))); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (InvItem i : mongo.find(query.with(Sort.by("sku")).limit(500), InvItem.class)) out.add(itemView(i));
        return out;
    }

    public Map<String, Object> saveItem(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        InvItem i = id == null ? new InvItem() : mongo.findOne(Query.query(org(c).and("_id").is(id)), InvItem.class);
        if (i == null) throw OpsException.notFound("item");
        if (id == null) {
            String sku = str(b.get("sku")).toUpperCase(Locale.ROOT);
            if (!CODE.matcher(sku).matches()) throw OpsException.invalid("INVALID_SKU", "The SKU is up to 40 letters, digits or . _ / -.");
            i.setId(UUID.randomUUID().toString()); i.setOrganizationId(c.org()); i.setSku(sku); i.setCreatedAt(Instant.now());
            String kind = b.get("kind") == null ? "GOODS" : str(b.get("kind"));
            if (!KINDS.contains(kind)) throw OpsException.invalid("INVALID_KIND", "Kind is GOODS or SERVICE.");
            i.setKind(kind);
        } else if (b.containsKey("sku") && !str(b.get("sku")).equalsIgnoreCase(i.getSku())) throw OpsException.invalid("SKU_FIXED", "A SKU can't be changed once created. Deactivate the item and add a new one.");
        String name = str(b.get("name"));
        if (name.isEmpty() || name.length() > 150) throw OpsException.invalid("INVALID_NAME", "Give it a name of at most 150 characters.");
        i.setName(name);
        if (b.containsKey("barcode")) { String bc = str(b.get("barcode")); if (bc.length() > 64) throw OpsException.invalid("INVALID_BARCODE", "A barcode is at most 64 characters."); i.setBarcode(bc.isEmpty() ? null : bc); }
        if (b.containsKey("category")) { String cat = str(b.get("category")); if (cat.length() > 60) throw OpsException.invalid("INVALID_CATEGORY", "A category is at most 60 characters."); i.setCategory(cat.isEmpty() ? null : cat); }
        if (b.containsKey("uom")) { String u = str(b.get("uom")); if (u.isEmpty() || u.length() > 15) throw OpsException.invalid("INVALID_UOM", "The unit is at most 15 characters."); i.setUom(u); }
        if (b.containsKey("reorderLevel")) i.setReorderLevel(qty(b.get("reorderLevel"), "The reorder level", true));
        if (b.containsKey("reorderQuantity")) i.setReorderQuantity(qty(b.get("reorderQuantity"), "The reorder quantity", true));
        if (b.containsKey("tracking") || b.containsKey("expiryRequired")) {
            String t = b.containsKey("tracking") ? str(b.get("tracking")).toUpperCase(Locale.ROOT) : (i.getTracking() == null ? "NONE" : i.getTracking());
            boolean exp = b.containsKey("expiryRequired") ? Boolean.parseBoolean(str(b.get("expiryRequired"))) : i.isExpiryRequired();
            if (!Set.of("NONE", "BATCH", "SERIAL").contains(t)) throw OpsException.invalid("INVALID_TRACKING", "Tracking is NONE, BATCH or SERIAL.");
            if (exp && !t.equals("BATCH")) throw OpsException.invalid("INVALID_TRACKING", "Only batch-tracked items can require an expiry date.");
            boolean changed = !t.equals(i.getTracking() == null ? "NONE" : i.getTracking()) || exp != i.isExpiryRequired();
            if (changed && id != null && "GOODS".equals(i.getKind()) && (mongo.exists(Query.query(org(c).and("itemId").is(id).and("onHand").ne(BigDecimal.ZERO)), InvStock.class) || mongo.exists(Query.query(org(c).and("itemId").is(id)), InvLot.class)))
                throw OpsException.conflict("TRACKING_LOCKED", "This item has stock or batch history. Tracking can only be changed while there is none.");
            if (!"GOODS".equals(i.getKind()) && !t.equals("NONE")) throw OpsException.invalid("INVALID_TRACKING", "Services aren't tracked.");
            i.setTracking(t); i.setExpiryRequired(exp);
        }
        if (b.containsKey("active")) i.setActive(Boolean.parseBoolean(str(b.get("active"))));
        try { mongo.save(i); } catch (DuplicateKeyException d) { throw OpsException.conflict("SKU_EXISTS", "An item with that SKU already exists."); }
        return itemView(i);
    }

    InvItem item(OpsContext.Ctx c, String id) {
        InvItem i = mongo.findOne(Query.query(org(c).and("_id").is(str(id))), InvItem.class);
        if (i == null) throw OpsException.notFound("item");
        return i;
    }

    // ───────────── warehouses ─────────────
    private Map<String, Object> whView(InvWarehouse w) { return Map.of("id", w.getId(), "code", w.getCode(), "name", w.getName(), "address", w.getAddress() == null ? "" : w.getAddress(), "active", w.isActive()); }

    public List<Map<String, Object>> warehouses(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (InvWarehouse w : mongo.find(Query.query(org(c)).with(Sort.by("code")), InvWarehouse.class)) out.add(whView(w));
        return out;
    }

    public Map<String, Object> saveWarehouse(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        InvWarehouse w = id == null ? new InvWarehouse() : mongo.findOne(Query.query(org(c).and("_id").is(id)), InvWarehouse.class);
        if (w == null) throw OpsException.notFound("warehouse");
        if (id == null) { String code = str(b.get("code")).toUpperCase(Locale.ROOT); if (!CODE.matcher(code).matches()) throw OpsException.invalid("INVALID_CODE", "The code is up to 40 letters, digits or . _ / -."); w.setId(UUID.randomUUID().toString()); w.setOrganizationId(c.org()); w.setCode(code); }
        String name = str(b.get("name"));
        if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give it a name of at most 100 characters.");
        w.setName(name);
        if (b.containsKey("address")) { String a = str(b.get("address")); if (a.length() > 300) throw OpsException.invalid("INVALID_ADDRESS", "The address is at most 300 characters."); w.setAddress(a.isEmpty() ? null : a); }
        if (b.containsKey("active")) {
            boolean act = Boolean.parseBoolean(str(b.get("active")));
            if (!act && id != null && mongo.exists(Query.query(org(c).and("warehouseId").is(id).and("onHand").gt(BigDecimal.ZERO)), InvStock.class)) throw OpsException.conflict("HAS_STOCK", "This warehouse still holds stock. Move or write it off first.");
            w.setActive(act);
        }
        try { mongo.save(w); } catch (DuplicateKeyException d) { throw OpsException.conflict("CODE_EXISTS", "A warehouse with that code already exists."); }
        return whView(w);
    }

    InvWarehouse warehouse(OpsContext.Ctx c, String id, boolean mustBeActive) {
        InvWarehouse w = mongo.findOne(Query.query(org(c).and("_id").is(str(id))), InvWarehouse.class);
        if (w == null) throw OpsException.notFound("warehouse");
        if (mustBeActive && !w.isActive()) throw OpsException.conflict("WAREHOUSE_INACTIVE", "That warehouse is inactive.");
        return w;
    }

    // ───────────── stock movements ─────────────
    private static String stockId(String org, String item, String wh) { return org + ":" + item + ":" + wh; }

    InvStock row(OpsContext.Ctx c, String itemId, String whId) {
        return mongo.findOne(Query.query(Criteria.where("_id").is(stockId(c.org(), itemId, whId))), InvStock.class);
    }

    private void log(OpsContext.Ctx c, String itemId, String whId, String type, BigDecimal signedQty, BigDecimal unitCost, String ref, String note, String group) { log(c, itemId, whId, type, signedQty, unitCost, ref, note, group, null); }

    private static final java.util.concurrent.atomic.AtomicLong LAST_AT = new java.util.concurrent.atomic.AtomicLong();
    /** Strictly increasing to the millisecond within this process, so the cost slices of one issue keep the order they were taken in when read back (Mongo stores milliseconds). */
    private static Instant nextAt() { return Instant.ofEpochMilli(LAST_AT.updateAndGet(prev -> Math.max(prev + 1, System.currentTimeMillis()))); }

    private void log(OpsContext.Ctx c, String itemId, String whId, String type, BigDecimal signedQty, BigDecimal unitCost, String ref, String note, String group, String lotNo) {
        InvMovement m = new InvMovement(); m.setLotNo(lotNo);
        m.setId(UUID.randomUUID().toString()); m.setOrganizationId(c.org()); m.setItemId(itemId); m.setWarehouseId(whId); m.setType(type); m.setQuantity(signedQty); m.setUnitCost(unitCost);
        m.setReference(ref); m.setNote(note); m.setGroupId(group); m.setBy(c.email()); m.setAt(nextAt());
        mongo.insert(m);
    }

    interface Change { void apply(InvStock s); }

    /** Applies a change to the stock row with a version check, retrying when someone else changed it first. Creates the row the first time. */
    InvStock mutate(OpsContext.Ctx c, String itemId, String whId, Change change) {
        for (int attempt = 0; attempt < 8; attempt++) {
            InvStock s = row(c, itemId, whId);
            try {
                if (s == null) {
                    s = new InvStock(); s.setId(stockId(c.org(), itemId, whId)); s.setOrganizationId(c.org()); s.setItemId(itemId); s.setWarehouseId(whId);
                    change.apply(s);
                    mongo.insert(s);
                    return s;
                }
                change.apply(s);
                return mongo.save(s);
            } catch (DuplicateKeyException | OptimisticLockingFailureException again) { /* someone else got there first: read again */ }
        }
        throw OpsException.conflict("BUSY", "That item is being changed by several people at once. Try again.");
    }

    private InvItem goods(OpsContext.Ctx c, String itemId) {
        InvItem i = item(c, itemId);
        if (!"GOODS".equals(i.getKind())) throw OpsException.invalid("NOT_STOCKED", "Services don't have stock.");
        if (!i.isActive()) throw OpsException.conflict("ITEM_INACTIVE", "That item is inactive.");
        return i;
    }

    // ───────────── batches and serial numbers ─────────────
    /** Which batch or serial numbers a movement is about. Empty for items that aren't tracked. {@code allowExpired} lets an issue take from a batch past its expiry date. */
    public record Lots(String lotNo, String expiryDate, List<String> serials, boolean allowExpired) {
        public static final Lots NONE = new Lots(null, null, List.of(), false);
        boolean empty() { return lotNo == null && expiryDate == null && (serials == null || serials.isEmpty()); }
    }
    record Take(String lotNo, String expiry, BigDecimal qty) {}

    private static String tracking(InvItem i) { return i.getTracking() == null ? "NONE" : i.getTracking(); }
    private static String lotId(OpsContext.Ctx c, String item, String wh, String lot) { return c.org() + ":" + item + ":" + wh + ":" + lot; }

    private static String lotNo(String v, String what) {
        String s = str(v);
        if (!CODE.matcher(s).matches()) throw OpsException.invalid("INVALID_LOT", what + " is up to 40 letters, digits or . _ / -.");
        return s;
    }
    private static String isoDate(String v) {
        try { return java.time.LocalDate.parse(str(v)).toString(); } catch (java.time.format.DateTimeParseException e) { throw OpsException.invalid("INVALID_EXPIRY", "Enter the expiry date as 2027-03-31."); }
    }

    private void putLots(OpsContext.Ctx c, String itemId, String whId, List<Take> takes) {
        for (Take t : takes) {
            org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update().inc("onHand", t.qty()).setOnInsert("organizationId", c.org()).setOnInsert("itemId", itemId).setOnInsert("warehouseId", whId).setOnInsert("lotNo", t.lotNo()).setOnInsert("receivedAt", Instant.now());
            if (t.expiry() != null) u.setOnInsert("expiryDate", t.expiry());
            mongo.upsert(Query.query(Criteria.where("_id").is(lotId(c, itemId, whId, t.lotNo()))), u, InvLot.class);
        }
    }

    /** Takes quantity out of batches (first to expire first when none is named) or out of the named serial numbers, each guarded so it can't go below zero. Puts back what it took if one step fails. */
    private List<Take> takeLots(OpsContext.Ctx c, InvItem item, String whId, BigDecimal qty, Lots spec) {
        String tr = tracking(item);
        if (tr.equals("NONE")) { if (!spec.empty()) throw OpsException.invalid("LOT_NOT_TRACKED", "This item isn't tracked by batch or serial number."); return List.of(); }
        List<Take> plan = new ArrayList<>();
        if (tr.equals("SERIAL")) {
            List<String> sers = spec.serials() == null ? List.of() : spec.serials();
            if (qty.stripTrailingZeros().scale() > 0 || new BigDecimal(sers.size()).compareTo(qty) != 0 || new HashSet<>(sers).size() != sers.size()) throw OpsException.invalid("SERIALS_REQUIRED", "Name each unit's serial number: " + qty.stripTrailingZeros().toPlainString() + " distinct serial numbers for this quantity.");
            for (String sn : sers) plan.add(new Take(lotNo(sn, "A serial number"), null, BigDecimal.ONE));
        } else if (spec.lotNo() != null) {
            plan.add(new Take(lotNo(spec.lotNo(), "A batch number"), null, qty));
        } else {
            List<InvLot> lots = new ArrayList<>(mongo.find(Query.query(org(c).and("itemId").is(item.getId()).and("warehouseId").is(whId).and("onHand").gt(BigDecimal.ZERO)), InvLot.class));
            String today = java.time.LocalDate.now().toString();
            lots.sort(Comparator.comparing((InvLot l) -> l.getExpiryDate() == null ? "9999-99-99" : l.getExpiryDate()).thenComparing(l -> l.getReceivedAt() == null ? Instant.EPOCH : l.getReceivedAt()));
            BigDecimal left = qty;
            for (InvLot l : lots) {
                if (left.signum() == 0) break;
                if (!spec.allowExpired() && l.getExpiryDate() != null && l.getExpiryDate().compareTo(today) < 0) continue;
                BigDecimal take = l.getOnHand().min(left);
                plan.add(new Take(l.getLotNo(), l.getExpiryDate(), take)); left = left.subtract(take);
            }
            if (left.signum() > 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + qty.subtract(left).stripTrailingZeros().toPlainString() + " is available in batches that haven't expired.");
        }
        List<Take> done = new ArrayList<>();
        String today = java.time.LocalDate.now().toString();
        for (Take t : plan) {
            InvLot got = mongo.findAndModify(Query.query(Criteria.where("_id").is(lotId(c, item.getId(), whId, t.lotNo())).and("onHand").gte(t.qty())), new org.springframework.data.mongodb.core.query.Update().inc("onHand", t.qty().negate()), org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(false), InvLot.class);
            if (got == null) { putLots(c, item.getId(), whId, done); throw OpsException.conflict(tr.equals("SERIAL") ? "SERIAL_NOT_IN_STOCK" : "INSUFFICIENT_STOCK", (tr.equals("SERIAL") ? "Serial number " : "Batch ") + t.lotNo() + (tr.equals("SERIAL") ? " isn't in stock in this warehouse." : " doesn't hold that much here.")); }
            if (!tr.equals("SERIAL") && spec.lotNo() != null && !spec.allowExpired() && got.getExpiryDate() != null && got.getExpiryDate().compareTo(today) < 0) { putLots(c, item.getId(), whId, new ArrayList<>(done) {{ add(t); }}); throw OpsException.conflict("LOT_EXPIRED", "Batch " + t.lotNo() + " expired on " + got.getExpiryDate() + "."); }
            done.add(new Take(t.lotNo(), got.getExpiryDate(), t.qty()));
        }
        return done;
    }

    /** Checks and shapes what a receipt says about batch or serial numbers. */
    private List<Take> receiptLots(OpsContext.Ctx c, InvItem item, String whId, BigDecimal qty, Lots spec) {
        String tr = tracking(item);
        if (tr.equals("NONE")) { if (!spec.empty()) throw OpsException.invalid("LOT_NOT_TRACKED", "This item isn't tracked by batch or serial number."); return List.of(); }
        if (tr.equals("SERIAL")) {
            List<String> sers = spec.serials() == null ? List.of() : spec.serials();
            if (qty.stripTrailingZeros().scale() > 0 || new BigDecimal(sers.size()).compareTo(qty) != 0 || sers.size() > 1000 || new HashSet<>(sers).size() != sers.size()) throw OpsException.invalid("SERIALS_REQUIRED", "Give " + qty.stripTrailingZeros().toPlainString() + " distinct serial numbers (at most 1,000 at a time).");
            List<Take> out = new ArrayList<>();
            for (String sn : sers) {
                String no = lotNo(sn, "A serial number");
                if (mongo.exists(Query.query(org(c).and("itemId").is(item.getId()).and("lotNo").is(no).and("onHand").gt(BigDecimal.ZERO)), InvLot.class)) throw OpsException.conflict("SERIAL_EXISTS", "Serial number " + no + " is already in stock.");
                out.add(new Take(no, null, BigDecimal.ONE));
            }
            return out;
        }
        if (spec.lotNo() == null) throw OpsException.invalid("LOT_REQUIRED", "This item is tracked by batch. Give the batch number.");
        String no = lotNo(spec.lotNo(), "A batch number");
        String exp = spec.expiryDate() == null || spec.expiryDate().isBlank() ? null : isoDate(spec.expiryDate());
        if (item.isExpiryRequired() && exp == null) throw OpsException.invalid("EXPIRY_REQUIRED", "This item needs an expiry date on every batch.");
        InvLot existing = mongo.findOne(Query.query(Criteria.where("_id").is(lotId(c, item.getId(), whId, no))), InvLot.class);
        if (existing != null && existing.getOnHand().signum() > 0 && !Objects.equals(existing.getExpiryDate(), exp)) throw OpsException.conflict("LOT_EXPIRY_MISMATCH", "Batch " + no + " is already here with a different expiry date.");
        return List.of(new Take(no, exp, qty));
    }

    // ───────────── valuation: weighted average (method null), FIFO and specific identification (cost layers on the stock row) ─────────────
    /** One slice of movement: a quantity from one lot (or none) at one unit cost. */
    record Piece(String lotNo, BigDecimal qty, BigDecimal cost, Instant at) {}
    static final String SETTINGS = "inv_settings";

    private static boolean layered(InvStock s) { return s.getMethod() != null; }

    /** The method a NEW stock row gets: the item's other rows if it has any, else the company policy for its category. Null is the weighted average. */
    String methodForNew(OpsContext.Ctx c, InvItem item) {
        InvStock any = mongo.findOne(Query.query(org(c).and("itemId").is(item.getId())), InvStock.class);
        if (any != null) return any.getMethod();
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), org.bson.Document.class, SETTINGS);
        String m = null;
        if (d != null && d.get("valuation") instanceof org.bson.Document v) {
            m = v.getString("default");
            if (item.getCategory() != null && v.get("byCategory") instanceof org.bson.Document bc && bc.getString(item.getCategory().trim().toLowerCase(Locale.ROOT)) != null) m = bc.getString(item.getCategory().trim().toLowerCase(Locale.ROOT));
        }
        if (m == null || m.equals("WEIGHTED_AVERAGE")) return null;
        if (m.equals("SPECIFIC") && tracking(item).equals("NONE")) throw OpsException.conflict("SPECIFIC_NEEDS_TRACKING", "Item " + item.getSku() + " is valued by specific identification but isn't tracked by batch or serial number.");
        return m;
    }

    private static void addLayer(InvStock st, String lotNo, String ref, BigDecimal qty, BigDecimal cost, Instant at) {
        InvStock.Layer l = new InvStock.Layer(); l.setId(UUID.randomUUID().toString()); l.setLotNo(lotNo); l.setRef(ref); l.setQty(qty); l.setUnitCost(cost); l.setAt(at == null ? Instant.now() : at);
        st.getLayers().add(l);
    }

    /** Average cost of a layered row = value of its layers / quantity. The layers must add up to the quantity on hand. */
    private static void reavg(InvStock st) {
        if (!layered(st)) return;
        BigDecimal q = BigDecimal.ZERO, v = BigDecimal.ZERO;
        for (InvStock.Layer l : st.getLayers()) { q = q.add(l.getQty()); v = v.add(l.getQty().multiply(l.getUnitCost())); }
        if (q.compareTo(st.getOnHand()) != 0) throw OpsException.conflict("LAYERS_OUT_OF_SYNC", "The cost layers of this item don't add up to its stock. Ask a manager to check it.");
        if (q.signum() > 0) st.setAvgCost(v.divide(q, COST_SCALE, RoundingMode.HALF_UP));
    }

    /** Takes {@code qty} out of the row's cost layers. FIFO takes the oldest; SPECIFIC takes from the layers of the named lots; {@code undoRef} takes the newest layers of one receipt. Weighted-average rows give one slice at the average. */
    private static List<Piece> consume(InvStock st, BigDecimal qty, List<Take> takes, String undoRef) {
        if (!layered(st)) return zip(takes, List.of(new Piece(null, qty, st.getAvgCost(), null)));
        List<Piece> out = new ArrayList<>();
        BigDecimal left = qty;
        if ("SPECIFIC".equals(st.getMethod())) {
            if (takes.isEmpty()) throw OpsException.conflict("SPECIFIC_NEEDS_LOT", "Name the batch or serial number: this item is valued by specific identification.");
            for (Take t : takes) {
                BigDecimal need = t.qty();
                for (InvStock.Layer l : st.getLayers()) {
                    if (need.signum() == 0) break;
                    if (!Objects.equals(l.getLotNo(), t.lotNo()) || l.getQty().signum() == 0) continue;
                    BigDecimal q = l.getQty().min(need); l.setQty(l.getQty().subtract(q)); need = need.subtract(q); out.add(new Piece(l.getLotNo(), q, l.getUnitCost(), l.getAt()));
                }
                if (need.signum() > 0) throw OpsException.conflict("LAYERS_OUT_OF_SYNC", "No cost is recorded for lot " + t.lotNo() + ". Ask a manager to check it.");
            }
            left = BigDecimal.ZERO;
        } else {
            List<InvStock.Layer> order = new ArrayList<>(st.getLayers());
            if (undoRef != null) { order.removeIf(l -> !undoRef.equals(l.getRef())); order.sort(Comparator.comparing((InvStock.Layer l) -> l.getAt()).reversed()); }
            else order.sort(Comparator.comparing(InvStock.Layer::getAt));
            List<Piece> slices = new ArrayList<>();
            for (InvStock.Layer l : order) {
                if (left.signum() == 0) break;
                if (l.getQty().signum() == 0) continue;
                BigDecimal q = l.getQty().min(left); l.setQty(l.getQty().subtract(q)); left = left.subtract(q); slices.add(new Piece(l.getLotNo(), q, l.getUnitCost(), l.getAt()));
            }
            out = undoRef != null ? slices : zip(takes, slices);
        }
        if (left.signum() > 0) throw OpsException.conflict("LAYERS_OUT_OF_SYNC", "The cost layers of this item don't cover its stock. Ask a manager to check it.");
        st.getLayers().removeIf(l -> l.getQty().signum() == 0);
        return out;
    }

    /** Pairs lot takes with cost slices (both in order) into pieces that carry the lot from one and the cost from the other. With no takes the slices stand as they are. */
    private static List<Piece> zip(List<Take> takes, List<Piece> slices) {
        if (takes.isEmpty()) return slices;
        List<Piece> out = new ArrayList<>();
        int i = 0; BigDecimal sliceLeft = slices.isEmpty() ? BigDecimal.ZERO : slices.get(0).qty();
        for (Take t : takes) {
            BigDecimal need = t.qty();
            while (need.signum() > 0 && i < slices.size()) {
                BigDecimal q = need.min(sliceLeft); Piece sl = slices.get(i);
                out.add(new Piece(t.lotNo(), q, sl.cost(), sl.at())); need = need.subtract(q); sliceLeft = sliceLeft.subtract(q);
                if (sliceLeft.signum() == 0) { i++; if (i < slices.size()) sliceLeft = slices.get(i).qty(); }
            }
        }
        return out;
    }

    /** Puts pieces back into the layers (a rollback of {@code consume}, or the receiving half of a transfer). */
    private static void restore(InvStock st, List<Piece> pieces, String ref) {
        for (Piece p : pieces) if (layered(st)) addLayer(st, p.lotNo(), ref, p.qty(), p.cost(), p.at());
    }

    /** Removes exactly these pieces again (newest layer with the same lot and cost first). */
    private static void removeExact(InvStock st, List<Piece> pieces) {
        if (!layered(st)) return;
        for (Piece p : pieces) {
            BigDecimal need = p.qty();
            List<InvStock.Layer> order = new ArrayList<>(st.getLayers()); order.sort(Comparator.comparing(InvStock.Layer::getAt).reversed());
            for (InvStock.Layer l : order) {
                if (need.signum() == 0) break;
                if (!Objects.equals(l.getLotNo(), p.lotNo()) || l.getUnitCost().compareTo(p.cost()) != 0) continue;
                BigDecimal q = l.getQty().min(need); l.setQty(l.getQty().subtract(q)); need = need.subtract(q);
            }
            if (need.signum() > 0) throw OpsException.conflict("LAYERS_OUT_OF_SYNC", "Could not take back the cost layer. Ask a manager to check it.");
        }
        st.getLayers().removeIf(l -> l.getQty().signum() == 0);
    }

    private static BigDecimal blended(List<Piece> ps) {
        BigDecimal q = BigDecimal.ZERO, v = BigDecimal.ZERO;
        for (Piece p : ps) { q = q.add(p.qty()); v = v.add(p.qty().multiply(p.cost())); }
        return q.signum() == 0 ? BigDecimal.ZERO : v.divide(q, COST_SCALE, RoundingMode.HALF_UP);
    }

    private void logPieces(OpsContext.Ctx c, String itemId, String whId, String type, boolean negative, List<Piece> pieces, String ref, String note, String group) {
        for (Piece p : pieces) log(c, itemId, whId, type, negative ? p.qty().negate() : p.qty(), p.cost(), ref, note, group, p.lotNo());
    }

    private static List<Piece> receiptPieces(List<Take> takes, BigDecimal qty, BigDecimal cost) {
        if (takes.isEmpty()) return List.of(new Piece(null, qty, cost, null));
        List<Piece> out = new ArrayList<>(); for (Take t : takes) out.add(new Piece(t.lotNo(), t.qty(), cost, null)); return out;
    }

    /** Adds stock at a cost and re-averages. Used by receipts, and by procurement when goods arrive. */
    public Map<String, Object> receive(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, BigDecimal unitCost, String reference, String note) {
        return receive(c, itemId, warehouseId, quantity, unitCost, null, Lots.NONE, reference, note);
    }

    public Map<String, Object> receive(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, BigDecimal unitCost, BigDecimal landedCost, Lots lots, String reference, String note) {
        return receive(c, itemId, warehouseId, quantity, unitCost, landedCost, lots, reference, note, null);
    }

    /**
     * Receipt with batch or serial numbers and an optional landed cost (freight, duty, handling: a total for the whole receipt, spread evenly over the quantity and added to the unit cost).
     * A tracked item needs its batch or serial numbers here. {@code group} ties the movements of one receipt together (used to post a receipt journal).
     */
    public Map<String, Object> receive(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, BigDecimal unitCost, BigDecimal landedCost, Lots lots, String reference, String note, String group) {
        c.requireManager();
        InvItem item = goods(c, itemId); warehouse(c, warehouseId, true);
        if (landedCost != null && landedCost.signum() < 0) throw OpsException.invalid("INVALID_COST", "A landed cost is zero or more.");
        BigDecimal cost = landedCost == null || landedCost.signum() == 0 ? unitCost : unitCost.add(landedCost.divide(quantity, COST_SCALE, RoundingMode.HALF_UP));
        String why = landedCost == null || landedCost.signum() == 0 ? note(note) : note((str(note).isEmpty() ? "" : str(note) + " · ") + "landed cost " + landedCost.stripTrailingZeros().toPlainString() + " included");
        String method = methodForNew(c, item);
        List<Take> takes = receiptLots(c, item, warehouseId, quantity, lots == null ? Lots.NONE : lots);
        List<Piece> pieces = receiptPieces(takes, quantity, cost);
        String rf = ref(reference);
        putLots(c, itemId, warehouseId, takes);
        InvStock s;
        try {
            s = mutate(c, itemId, warehouseId, st -> {
                if (st.getVersion() == null) st.setMethod(method);
                BigDecimal total = st.getOnHand().add(quantity);
                BigDecimal value = st.getOnHand().multiply(st.getAvgCost()).add(quantity.multiply(cost));
                if (layered(st)) { Instant now = Instant.now(); for (Piece p : pieces) addLayer(st, p.lotNo(), rf, p.qty(), p.cost(), now); st.setOnHand(total); reavg(st); }
                else { st.setAvgCost(value.divide(total, COST_SCALE, RoundingMode.HALF_UP)); st.setOnHand(total); }
            });
        } catch (RuntimeException e) { putLots(c, itemId, warehouseId, takes.stream().map(t -> new Take(t.lotNo(), t.expiry(), t.qty().negate())).toList()); throw e; }
        logPieces(c, itemId, warehouseId, "RECEIPT", false, pieces, rf, why, group);
        return stockView(s);
    }

    /** Removes stock at its cost (the average, or the layers' cost under FIFO / specific identification). Refuses when it would go below what is reserved, so a reservation is never broken. */
    public Map<String, Object> issue(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, String reference, String note) {
        return issue(c, itemId, warehouseId, quantity, Lots.NONE, reference, note);
    }

    /** Issue from named batches or serial numbers. A batch-tracked item with none named is issued first-to-expire-first-out, skipping expired batches. */
    public Map<String, Object> issue(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, Lots lots, String reference, String note) {
        return issueInternal(c, itemId, warehouseId, quantity, lots, reference, note, null, null);
    }

    /** Takes back a receipt that has just been made (it removes that receipt's own cost layers, not the oldest ones). Used when a later step of a goods receipt fails. */
    public Map<String, Object> reverseReceipt(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, String receiptReference, String note) {
        return reverseReceipt(c, itemId, warehouseId, quantity, receiptReference, note, Lots.NONE);
    }

    /** As above, for a receipt that named batch or serial numbers: those exact lots come out again. */
    public Map<String, Object> reverseReceipt(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, String receiptReference, String note, Lots lots) {
        return issueInternal(c, itemId, warehouseId, quantity, lots, receiptReference, note, receiptReference, null);
    }

    /** The one place stock leaves a row. {@code consumeReservation} releases that much reservation in the same write (dispatch), so nothing can slip in between. */
    Map<String, Object> issueInternal(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, Lots lots, String reference, String note, String undoRef, BigDecimal consumeReservation) {
        c.requireManager();
        InvItem item = goods(c, itemId); warehouse(c, warehouseId, false);
        List<Take> takes = takeLots(c, item, warehouseId, quantity, lots == null ? Lots.NONE : lots);
        List<List<Piece>> out = new ArrayList<>();
        InvStock s;
        try {
            s = mutate(c, itemId, warehouseId, st -> {
                out.clear();
                BigDecimal res = consumeReservation == null ? BigDecimal.ZERO : consumeReservation;
                if (res.compareTo(st.getReserved()) > 0) throw OpsException.conflict("NOT_RESERVED", "Only " + st.getReserved().stripTrailingZeros().toPlainString() + " is reserved.");
                BigDecimal avail = st.getOnHand().subtract(st.getReserved()).add(res);
                if (avail.compareTo(quantity) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + avail.stripTrailingZeros().toPlainString() + " available.").with("available", avail);
                out.add(consume(st, quantity, takes, undoRef)); st.setOnHand(st.getOnHand().subtract(quantity)); st.setReserved(st.getReserved().subtract(res)); reavg(st);
            });
        } catch (RuntimeException e) { putLots(c, itemId, warehouseId, takes); throw e; }
        logPieces(c, itemId, warehouseId, "ISSUE", true, out.get(0), ref(reference), note(note), null);
        return stockView(s);
    }

    /** Physical count: sets what is on the shelf. The difference is logged as an adjustment at cost (the average, or the layers' cost). A reason is required. A batch-tracked item is counted one batch at a time. */
    public Map<String, Object> count(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal counted, String reason) {
        return count(c, itemId, warehouseId, counted, null, reason);
    }

    public Map<String, Object> count(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal counted, String lotNo, String reason) {
        c.requireManager();
        InvItem item = goods(c, itemId); warehouse(c, warehouseId, false);
        String why = str(reason);
        if (why.isEmpty() || why.length() > 300) throw OpsException.invalid("REASON_REQUIRED", "Say why, in at most 300 characters.");
        String tr = tracking(item);
        if (tr.equals("SERIAL")) throw OpsException.conflict("COUNT_NOT_FOR_SERIAL", "Serial-tracked items aren't counted as a number. Receive or issue the serial numbers that differ.");
        if (tr.equals("NONE") && lotNo != null) throw OpsException.invalid("LOT_NOT_TRACKED", "This item isn't tracked by batch or serial number.");
        if (tr.equals("BATCH") && lotNo == null) throw OpsException.invalid("LOT_REQUIRED", "This item is tracked by batch. Count one batch at a time and give its batch number.");
        String method = methodForNew(c, item);
        List<List<Piece>> adj = new ArrayList<>(); BigDecimal[] delta = new BigDecimal[1];
        String lotKey = null; BigDecimal lotBefore = null;
        if (tr.equals("BATCH")) {
            lotKey = lotId(c, itemId, warehouseId, lotNo(lotNo, "A batch number"));
            InvLot l = mongo.findOne(Query.query(Criteria.where("_id").is(lotKey)), InvLot.class);
            if (l == null) throw OpsException.notFound("batch");
            lotBefore = l.getOnHand();
        }
        final BigDecimal lb = lotBefore;
        InvStock s = mutate(c, itemId, warehouseId, st -> {
            adj.clear();
            if (st.getVersion() == null) st.setMethod(method);
            BigDecimal target = lb == null ? counted : st.getOnHand().add(counted.subtract(lb));
            if (target.compareTo(st.getReserved()) < 0) throw OpsException.conflict("BELOW_RESERVED", "That is less than the " + st.getReserved().stripTrailingZeros().toPlainString() + " reserved. Release reservations first.");
            delta[0] = target.subtract(st.getOnHand());
            if (delta[0].signum() > 0) { List<Piece> ps = List.of(new Piece(lotNo, delta[0], st.getAvgCost(), Instant.now())); if (layered(st)) addLayer(st, lotNo, "COUNT", delta[0], st.getAvgCost(), ps.get(0).at()); adj.add(ps); }
            else if (delta[0].signum() < 0) adj.add(consume(st, delta[0].negate(), lotNo == null ? List.of() : List.of(new Take(lotNo, null, delta[0].negate())), null));
            else adj.add(List.of());
            st.setOnHand(target); reavg(st);
        });
        if (lotKey != null) {
            InvLot upd = mongo.findAndModify(Query.query(Criteria.where("_id").is(lotKey).and("onHand").is(lotBefore)), new org.springframework.data.mongodb.core.query.Update().set("onHand", counted), org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), InvLot.class);
            if (upd == null) {
                List<Piece> ps = adj.get(0);
                mutate(c, itemId, warehouseId, st -> { if (delta[0].signum() > 0) removeExact(st, ps); else restore(st, ps, "COUNT-UNDO"); st.setOnHand(st.getOnHand().subtract(delta[0])); reavg(st); });
                throw OpsException.conflict("BUSY", "That batch changed while it was being counted. Count again.");
            }
        }
        if (delta[0].signum() != 0) for (Piece p : adj.get(0)) log(c, itemId, warehouseId, "ADJUSTMENT", delta[0].signum() > 0 ? p.qty() : p.qty().negate(), p.cost(), "COUNT", why, null, lotNo);
        return stockView(s);
    }

    /** Moves stock between warehouses at the cost it had (average, or layer by layer). The two halves are separate writes: if receiving fails, the issue is put back. */
    public Map<String, Object> transfer(OpsContext.Ctx c, String itemId, String fromId, String toId, BigDecimal quantity, String note) {
        return transfer(c, itemId, fromId, toId, quantity, Lots.NONE, note);
    }

    public Map<String, Object> transfer(OpsContext.Ctx c, String itemId, String fromId, String toId, BigDecimal quantity, Lots lots, String note) {
        c.requireManager();
        if (fromId == null || fromId.equals(toId)) throw OpsException.invalid("SAME_WAREHOUSE", "Choose two different warehouses.");
        InvItem item = goods(c, itemId); warehouse(c, fromId, false); warehouse(c, toId, true);
        String group = UUID.randomUUID().toString();
        String method = methodForNew(c, item);
        List<Take> takes = takeLots(c, item, fromId, quantity, lots == null ? Lots.NONE : lots);
        List<List<Piece>> pcs = new ArrayList<>();
        try {
            mutate(c, itemId, fromId, st -> {
                pcs.clear();
                if (st.getOnHand().subtract(st.getReserved()).compareTo(quantity) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + st.getOnHand().subtract(st.getReserved()).stripTrailingZeros().toPlainString() + " available.");
                pcs.add(consume(st, quantity, takes, null)); st.setOnHand(st.getOnHand().subtract(quantity)); reavg(st);
            });
        } catch (RuntimeException e) { putLots(c, itemId, fromId, takes); throw e; }
        List<Piece> pieces = pcs.get(0);
        try {
            putLots(c, itemId, toId, takes);
            mutate(c, itemId, toId, st -> {
                if (st.getVersion() == null) st.setMethod(method);
                BigDecimal total = st.getOnHand().add(quantity);
                if (layered(st)) { restore(st, pieces, "TRANSFER"); st.setOnHand(total); reavg(st); }
                else { BigDecimal value = st.getOnHand().multiply(st.getAvgCost()).add(quantity.multiply(blended(pieces))); st.setAvgCost(value.divide(total, COST_SCALE, RoundingMode.HALF_UP)); st.setOnHand(total); }
            });
        } catch (RuntimeException e) {
            putLots(c, itemId, toId, takes.stream().map(t -> new Take(t.lotNo(), t.expiry(), t.qty().negate())).toList());
            putLots(c, itemId, fromId, takes);
            mutate(c, itemId, fromId, st -> { restore(st, pieces, "TRANSFER-UNDO"); st.setOnHand(st.getOnHand().add(quantity)); reavg(st); });
            throw e;
        }
        logPieces(c, itemId, fromId, "TRANSFER_OUT", true, pieces, "TRANSFER", note(note), group);
        logPieces(c, itemId, toId, "TRANSFER_IN", false, pieces, "TRANSFER", note(note), group);
        return Map.of("groupId", group, "quantity", quantity, "unitCost", blended(pieces));
    }

    // ───────────── batches, serials and expiry (reading) ─────────────
    public List<Map<String, Object>> lots(OpsContext.Ctx c, String itemId, String warehouseId, Integer expiringWithinDays) {
        Query q = Query.query(org(c).and("onHand").gt(BigDecimal.ZERO));
        if (itemId != null && !itemId.isBlank()) q.addCriteria(Criteria.where("itemId").is(itemId));
        if (warehouseId != null && !warehouseId.isBlank()) q.addCriteria(Criteria.where("warehouseId").is(warehouseId));
        String today = java.time.LocalDate.now().toString(), until = expiringWithinDays == null ? null : java.time.LocalDate.now().plusDays(Math.max(0, expiringWithinDays)).toString();
        if (until != null) q.addCriteria(Criteria.where("expiryDate").ne(null).lte(until));
        List<Map<String, Object>> out = new ArrayList<>();
        for (InvLot l : mongo.find(q.with(Sort.by("expiryDate", "lotNo")).limit(2000), InvLot.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemId", l.getItemId()); m.put("warehouseId", l.getWarehouseId()); m.put("lotNo", l.getLotNo()); m.put("expiryDate", l.getExpiryDate()); m.put("onHand", l.getOnHand()); m.put("expired", l.getExpiryDate() != null && l.getExpiryDate().compareTo(today) < 0);
            out.add(m);
        }
        return out;
    }

    /** Holds stock for an order. Reserved stock can't be issued or transferred by anyone else. */
    public Map<String, Object> reserve(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, boolean release) {
        c.requireManager();
        goods(c, itemId); warehouse(c, warehouseId, false);
        InvStock s = mutate(c, itemId, warehouseId, st -> {
            if (release) { if (st.getReserved().compareTo(quantity) < 0) throw OpsException.conflict("NOT_RESERVED", "Only " + st.getReserved().stripTrailingZeros().toPlainString() + " is reserved."); st.setReserved(st.getReserved().subtract(quantity)); }
            else { if (st.getOnHand().subtract(st.getReserved()).compareTo(quantity) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + st.getOnHand().subtract(st.getReserved()).stripTrailingZeros().toPlainString() + " available."); st.setReserved(st.getReserved().add(quantity)); }
        });
        return stockView(s);
    }

    private static String ref(String r) { String s = str(r); if (s.length() > 60) throw OpsException.invalid("INVALID_REFERENCE", "A reference is at most 60 characters."); return s.isEmpty() ? null : s; }
    private static String note(String n) { String s = str(n); if (s.length() > 300) throw OpsException.invalid("INVALID_NOTE", "A note is at most 300 characters."); return s.isEmpty() ? null : s; }

    private Map<String, Object> stockView(InvStock s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("itemId", s.getItemId()); m.put("warehouseId", s.getWarehouseId()); m.put("onHand", s.getOnHand()); m.put("reserved", s.getReserved()); m.put("available", s.getOnHand().subtract(s.getReserved())); m.put("avgCost", s.getAvgCost());
        m.put("value", s.getOnHand().multiply(s.getAvgCost()).setScale(2, RoundingMode.HALF_UP));
        return m;
    }

    // ───────────── reading ─────────────
    public List<Map<String, Object>> stock(OpsContext.Ctx c, String itemId, String warehouseId) {
        Query q = Query.query(org(c));
        if (itemId != null && !itemId.isBlank()) q.addCriteria(Criteria.where("itemId").is(itemId));
        if (warehouseId != null && !warehouseId.isBlank()) q.addCriteria(Criteria.where("warehouseId").is(warehouseId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (InvStock s : mongo.find(q.limit(2000), InvStock.class)) if (s.getOnHand().signum() != 0 || s.getReserved().signum() != 0) out.add(stockView(s));
        return out;
    }

    public List<Map<String, Object>> movements(OpsContext.Ctx c, String itemId, int limit) {
        Query q = Query.query(org(c));
        if (itemId != null && !itemId.isBlank()) q.addCriteria(Criteria.where("itemId").is(itemId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (InvMovement m : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "at")).limit(Math.max(1, Math.min(500, limit))), InvMovement.class)) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", m.getId()); v.put("itemId", m.getItemId()); v.put("warehouseId", m.getWarehouseId()); v.put("type", m.getType()); v.put("quantity", m.getQuantity()); v.put("unitCost", m.getUnitCost()); v.put("reference", m.getReference()); v.put("note", m.getNote()); v.put("lotNo", m.getLotNo()); v.put("by", m.getBy()); v.put("at", m.getAt().toString());
            out.add(v);
        }
        return out;
    }

    /** Totals per item across warehouses, the items at or under their reorder level, stock value, and items with stock but no issue for {@code deadDays}. */
    public Map<String, Object> overview(OpsContext.Ctx c, int deadDays) {
        Map<String, BigDecimal> onHand = new HashMap<>(), reserved = new HashMap<>();
        BigDecimal value = BigDecimal.ZERO;
        for (InvStock s : mongo.find(Query.query(org(c)), InvStock.class)) {
            onHand.merge(s.getItemId(), s.getOnHand(), BigDecimal::add); reserved.merge(s.getItemId(), s.getReserved(), BigDecimal::add);
            value = value.add(s.getOnHand().multiply(s.getAvgCost()));
        }
        Instant cutoff = Instant.now().minus(Duration.ofDays(Math.max(1, deadDays)));
        Set<String> issuedRecently = new HashSet<>();
        for (InvMovement m : mongo.find(Query.query(org(c).and("type").is("ISSUE").and("at").gte(cutoff)), InvMovement.class)) issuedRecently.add(m.getItemId());
        List<Map<String, Object>> low = new ArrayList<>(), dead = new ArrayList<>();
        for (InvItem i : mongo.find(Query.query(org(c).and("active").is(true).and("kind").is("GOODS")), InvItem.class)) {
            BigDecimal have = onHand.getOrDefault(i.getId(), BigDecimal.ZERO);
            if (i.getReorderLevel().signum() > 0 && have.compareTo(i.getReorderLevel()) <= 0) low.add(Map.of("itemId", i.getId(), "sku", i.getSku(), "name", i.getName(), "onHand", have, "reorderLevel", i.getReorderLevel(), "suggestedOrder", i.getReorderQuantity()));
            if (have.signum() > 0 && !issuedRecently.contains(i.getId())) dead.add(Map.of("itemId", i.getId(), "sku", i.getSku(), "name", i.getName(), "onHand", have));
        }
        return Map.of("stockValue", value.setScale(2, RoundingMode.HALF_UP), "lowStock", low, "noRecentIssues", dead, "deadStockDays", deadDays);
    }
}
