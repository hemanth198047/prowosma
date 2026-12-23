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
        m.put("reorderLevel", i.getReorderLevel()); m.put("reorderQuantity", i.getReorderQuantity()); m.put("active", i.isActive());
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

    private InvStock row(OpsContext.Ctx c, String itemId, String whId) {
        return mongo.findOne(Query.query(Criteria.where("_id").is(stockId(c.org(), itemId, whId))), InvStock.class);
    }

    private void log(OpsContext.Ctx c, String itemId, String whId, String type, BigDecimal signedQty, BigDecimal unitCost, String ref, String note, String group) {
        InvMovement m = new InvMovement();
        m.setId(UUID.randomUUID().toString()); m.setOrganizationId(c.org()); m.setItemId(itemId); m.setWarehouseId(whId); m.setType(type); m.setQuantity(signedQty); m.setUnitCost(unitCost);
        m.setReference(ref); m.setNote(note); m.setGroupId(group); m.setBy(c.email()); m.setAt(Instant.now());
        mongo.insert(m);
    }

    interface Change { void apply(InvStock s); }

    /** Applies a change to the stock row with a version check, retrying when someone else changed it first. Creates the row the first time. */
    private InvStock mutate(OpsContext.Ctx c, String itemId, String whId, Change change) {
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

    /** Adds stock at a cost and re-averages. Used by receipts, and by procurement when goods arrive. */
    public Map<String, Object> receive(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, BigDecimal unitCost, String reference, String note) {
        c.requireManager();
        goods(c, itemId); warehouse(c, warehouseId, true);
        InvStock s = mutate(c, itemId, warehouseId, st -> {
            BigDecimal total = st.getOnHand().add(quantity);
            BigDecimal value = st.getOnHand().multiply(st.getAvgCost()).add(quantity.multiply(unitCost));
            st.setAvgCost(value.divide(total, COST_SCALE, RoundingMode.HALF_UP)); st.setOnHand(total);
        });
        log(c, itemId, warehouseId, "RECEIPT", quantity, unitCost, ref(reference), note(note), null);
        return stockView(s);
    }

    /** Removes stock at the current average cost. Refuses when it would go below what is reserved, so a reservation is never broken. */
    public Map<String, Object> issue(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal quantity, String reference, String note) {
        c.requireManager();
        goods(c, itemId); warehouse(c, warehouseId, false);
        BigDecimal[] cost = new BigDecimal[1];
        InvStock s = mutate(c, itemId, warehouseId, st -> {
            if (st.getOnHand().subtract(st.getReserved()).compareTo(quantity) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + st.getOnHand().subtract(st.getReserved()).stripTrailingZeros().toPlainString() + " available.").with("available", st.getOnHand().subtract(st.getReserved()));
            cost[0] = st.getAvgCost(); st.setOnHand(st.getOnHand().subtract(quantity));
        });
        log(c, itemId, warehouseId, "ISSUE", quantity.negate(), cost[0], ref(reference), note(note), null);
        return stockView(s);
    }

    /** Physical count: sets what is on the shelf. The difference is logged as an adjustment at the average cost. A reason is required. */
    public Map<String, Object> count(OpsContext.Ctx c, String itemId, String warehouseId, BigDecimal counted, String reason) {
        c.requireManager();
        goods(c, itemId); warehouse(c, warehouseId, false);
        String why = str(reason);
        if (why.isEmpty() || why.length() > 300) throw OpsException.invalid("REASON_REQUIRED", "Say why, in at most 300 characters.");
        BigDecimal[] delta = new BigDecimal[1], cost = new BigDecimal[1];
        InvStock s = mutate(c, itemId, warehouseId, st -> {
            if (counted.compareTo(st.getReserved()) < 0) throw OpsException.conflict("BELOW_RESERVED", "That is less than the " + st.getReserved().stripTrailingZeros().toPlainString() + " reserved. Release reservations first.");
            delta[0] = counted.subtract(st.getOnHand()); cost[0] = st.getAvgCost(); st.setOnHand(counted);
        });
        if (delta[0].signum() != 0) log(c, itemId, warehouseId, "ADJUSTMENT", delta[0], cost[0], "COUNT", why, null);
        return stockView(s);
    }

    /** Moves stock between warehouses at the source's average cost. The two halves are separate writes: if receiving fails, the issue is put back. */
    public Map<String, Object> transfer(OpsContext.Ctx c, String itemId, String fromId, String toId, BigDecimal quantity, String note) {
        c.requireManager();
        if (fromId == null || fromId.equals(toId)) throw OpsException.invalid("SAME_WAREHOUSE", "Choose two different warehouses.");
        goods(c, itemId); warehouse(c, fromId, false); warehouse(c, toId, true);
        String group = UUID.randomUUID().toString();
        BigDecimal[] cost = new BigDecimal[1];
        mutate(c, itemId, fromId, st -> {
            if (st.getOnHand().subtract(st.getReserved()).compareTo(quantity) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Only " + st.getOnHand().subtract(st.getReserved()).stripTrailingZeros().toPlainString() + " available.");
            cost[0] = st.getAvgCost(); st.setOnHand(st.getOnHand().subtract(quantity));
        });
        try {
            mutate(c, itemId, toId, st -> {
                BigDecimal total = st.getOnHand().add(quantity);
                st.setAvgCost(st.getOnHand().multiply(st.getAvgCost()).add(quantity.multiply(cost[0])).divide(total, COST_SCALE, RoundingMode.HALF_UP)); st.setOnHand(total);
            });
        } catch (RuntimeException e) {
            mutate(c, itemId, fromId, st -> st.setOnHand(st.getOnHand().add(quantity)));
            throw e;
        }
        log(c, itemId, fromId, "TRANSFER_OUT", quantity.negate(), cost[0], "TRANSFER", note(note), group);
        log(c, itemId, toId, "TRANSFER_IN", quantity, cost[0], "TRANSFER", note(note), group);
        return Map.of("groupId", group, "quantity", quantity, "unitCost", cost[0]);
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
            v.put("id", m.getId()); v.put("itemId", m.getItemId()); v.put("warehouseId", m.getWarehouseId()); v.put("type", m.getType()); v.put("quantity", m.getQuantity()); v.put("unitCost", m.getUnitCost()); v.put("reference", m.getReference()); v.put("note", m.getNote()); v.put("by", m.getBy()); v.put("at", m.getAt().toString());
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
