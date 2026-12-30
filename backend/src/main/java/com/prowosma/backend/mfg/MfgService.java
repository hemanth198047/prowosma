package com.prowosma.backend.mfg;

import com.prowosma.backend.inventory.InventoryService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Manufacturing: work centres, multi-level bills of materials with routings, material requirements, production orders with work orders, consumption, quality checks, scrap, costing and variances.
 * Stock moves through Inventory: components are held when an order is released, issued as they are used, and finished goods are received at the real cost of the run.
 * Rates (labour, machine, overhead) are typed by an admin; nothing is assumed. Nothing is posted to accounting.
 * Sub-assemblies are made by their own production orders; an order's component list is the top level of its bill.
 */
@Service
public class MfgService {
    static final String WC = "mf_workcenters", BOMS = "mf_boms", MOS = "mf_orders", INSP = "mf_inspections", SERIALS = "mf_serials", PM = "mf_pm";
    private final OpsStore store;
    private final InventoryService inventory;
    private final MfgSubcontract sub;

    public MfgService(OpsStore store, InventoryService inventory, MfgSubcontract sub) { this.store = store; this.inventory = inventory; this.sub = sub; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static BigDecimal q3(BigDecimal b) { return b.setScale(3, RoundingMode.HALF_UP); }
    private static BigDecimal m2(BigDecimal b) { return b.setScale(2, RoundingMode.HALF_UP); }

    // ───────────── work centres ─────────────
    public Map<String, Object> saveWorkCenter(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("code", text(b, "code", 20, true).toUpperCase(Locale.ROOT)) : store.get(c, WC, id, "work centre");
        d.put("name", text(b, "name", 80, true));
        d.put("machines", num(b.get("machines") == null ? "1" : b.get("machines"), "Machines", 0, false, true).intValue());
        BigDecimal h = num(b.get("hoursPerDay") == null ? "8" : b.get("hoursPerDay"), "Hours per day", 2, false, true); if (h.compareTo(new BigDecimal("24")) > 0) throw OpsException.invalid("INVALID_HOURS", "At most 24 hours a day."); d.put("hoursPerDay", dec(h));
        for (String k : new String[]{"laborCostPerHour", "machineCostPerHour", "overheadPercent"}) if (b.containsKey(k) || id == null) d.put(k, dec(Optional.ofNullable(num(b.get(k), k, 2, true, false)).orElse(BigDecimal.ZERO)));
        if (b.containsKey("pmEveryDays")) { BigDecimal p = num(b.get("pmEveryDays"), "Maintenance interval", 0, false, false); d.put("pmEveryDays", p == null ? null : p.intValue()); }
        try { if (id == null) store.insert(c, WC, d); else store.save(WC, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("CODE_EXISTS", "A work centre with that code exists."); }
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> workCenters(OpsContext.Ctx c) { return OpsStore.views(store.list(c, WC, null, Sort.by("code"), 200)); }

    // ───────────── bills of materials ─────────────
    private Document goodsItem(OpsContext.Ctx c, String id) {
        Document i = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(id)), Document.class, "inv_items");
        if (i == null || !"GOODS".equals(i.getString("kind"))) throw OpsException.invalid("UNKNOWN_ITEM", "Use a goods item that exists in Inventory.");
        return i;
    }

    public Map<String, Object> saveBom(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String product = text(b, "productItemId", 80, true); goodsItem(c, product);
        BigDecimal out = num(b.get("outputQty") == null ? "1" : b.get("outputQty"), "Output quantity", 3, false, true);
        List<Document> lines = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Map<String, Object> l : maps(b.get("lines"))) {
            String item = text(l, "itemId", 80, true); goodsItem(c, item);
            if (item.equals(product)) throw OpsException.invalid("SELF_COMPONENT", "A product can't be a component of itself.");
            if (!seen.add(item)) throw OpsException.invalid("DUPLICATE_COMPONENT", "A component is listed twice.");
            BigDecimal scrap = Optional.ofNullable(num(l.get("scrapPercent"), "Scrap %", 2, true, false)).orElse(BigDecimal.ZERO); if (scrap.compareTo(new BigDecimal("100")) > 0) throw OpsException.invalid("INVALID_SCRAP", "Scrap is at most 100%.");
            lines.add(new Document("itemId", item).append("quantity", dec(num(l.get("quantity"), "Quantity", 3, false, true))).append("scrapPercent", dec(scrap)));
        }
        if (lines.isEmpty() || lines.size() > 200) throw OpsException.invalid("INVALID_LINES", "A bill has between 1 and 200 components.");
        List<Document> ops = new ArrayList<>(); int seq = 0;
        for (Map<String, Object> o : maps(b.get("operations"))) {
            String wc = text(o, "workCenterId", 80, true); store.get(c, WC, wc, "work centre");
            Document op = new Document("seq", ++seq).append("workCenterId", wc).append("name", text(o, "name", 80, true)).append("setupMinutes", dec(Optional.ofNullable(num(o.get("setupMinutes"), "Set-up minutes", 2, true, false)).orElse(BigDecimal.ZERO))).append("runMinutesPerUnit", dec(num(o.get("runMinutesPerUnit"), "Run minutes per unit", 2, true, true)));
            if (Boolean.TRUE.equals(o.get("subcontract"))) op.append("subcontract", true).append("vendor", text(o, "vendor", 100, true));
            ops.add(op);
        }
        if (ops.size() > 50) throw OpsException.invalid("TOO_MANY_OPS", "At most 50 operations.");
        int version = (int) store.mongo().count(Query.query(Criteria.where("organizationId").is(c.org()).and("productItemId").is(product)), BOMS) + 1;
        Document d = new Document("productItemId", product).append("version", version).append("outputQty", dec(out)).append("lines", lines).append("operations", ops).append("status", "DRAFT").append("note", text(b, "note", 300, false));
        checkCycles(c, product, lines, new ArrayList<>(List.of(product)), 0);
        store.insert(c, BOMS, d);
        return OpsStore.view(d);
    }

    /** A multi-level bill must not loop back on itself (a part that contains the thing that contains it). Looks through active bills, to at most 10 levels. */
    private void checkCycles(OpsContext.Ctx c, String root, List<Document> lines, List<String> path, int depth) {
        if (depth > 10) throw OpsException.invalid("TOO_DEEP", "The bill goes more than 10 levels deep.");
        for (Document l : lines) {
            String item = l.getString("itemId");
            if (item.equals(root) || path.contains(item)) throw OpsException.invalid("BOM_LOOP", "This bill would loop: " + item + " already contains this product.");
            Document sub = activeBom(c, item);
            if (sub != null) { List<String> p2 = new ArrayList<>(path); p2.add(item); checkCycles(c, root, docs(sub.get("lines")), p2, depth + 1); }
        }
    }

    private Document activeBom(OpsContext.Ctx c, String productItemId) { return store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("productItemId").is(productItemId).and("status").is("ACTIVE")), Document.class, BOMS); }

    public Map<String, Object> activateBom(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, BOMS, id, "bill of materials");
        checkCycles(c, d.getString("productItemId"), docs(d.get("lines")), new ArrayList<>(List.of(d.getString("productItemId"))), 0);
        if (!store.claim(c, BOMS, id, List.of("DRAFT"), new Update().set("status", "ACTIVE").set("activatedBy", c.email()))) throw OpsException.conflict("NOT_DRAFT", "Only a draft bill can be activated.");
        store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(c.org()).and("productItemId").is(d.getString("productItemId")).and("status").is("ACTIVE").and("_id").ne(id)), new Update().set("status", "ARCHIVED"), BOMS);
        store.audit(c, "manufacturing", "bom", id, "ACTIVATED", null);
        return OpsStore.view(store.get(c, BOMS, id, "bill of materials"));
    }

    public List<Map<String, Object>> boms(OpsContext.Ctx c) { return OpsStore.views(store.list(c, BOMS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 500)); }

    // ───────────── material requirements ─────────────
    private void explode(OpsContext.Ctx c, String item, BigDecimal qty, boolean expand, int depth, Map<String, BigDecimal> need, List<String> path) {
        Document bom = activeBom(c, item);
        if (bom == null) throw OpsException.invalid("NO_ACTIVE_BOM", "There is no active bill of materials for " + item + ".");
        if (depth > 10) throw OpsException.invalid("TOO_DEEP", "The bill goes more than 10 levels deep.");
        BigDecimal per = qty.divide(bd(bom.get("outputQty")), 6, RoundingMode.HALF_UP);
        for (Document l : docs(bom.get("lines"))) {
            BigDecimal r = per.multiply(bd(l.get("quantity"))).multiply(BigDecimal.ONE.add(bd(l.get("scrapPercent")).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP)));
            String it = l.getString("itemId");
            if (path.contains(it)) throw OpsException.invalid("BOM_LOOP", "The bills loop through " + it + ".");
            if (expand && activeBom(c, it) != null) { List<String> p = new ArrayList<>(path); p.add(it); explode(c, it, r, true, depth + 1, need, p); } else need.merge(it, r, BigDecimal::add);
        }
    }

    private BigDecimal available(OpsContext.Ctx c, String itemId, String warehouseId) {
        Criteria cr = Criteria.where("organizationId").is(c.org()).and("itemId").is(itemId); if (warehouseId != null) cr = cr.and("warehouseId").is(warehouseId);
        BigDecimal t = BigDecimal.ZERO; for (Document s : store.mongo().find(Query.query(cr), Document.class, "inv_stock")) t = t.add(bd(s.get("onHand")).subtract(bd(s.get("reserved")))); return t;
    }

    public List<Map<String, Object>> mrp(OpsContext.Ctx c, String productItemId, String qty, String warehouseId, boolean expand) {
        BigDecimal q = num(qty, "Quantity", 3, false, true);
        Map<String, BigDecimal> need = new TreeMap<>(); explode(c, productItemId, q, expand, 0, need, new ArrayList<>(List.of(productItemId)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> e : need.entrySet()) {
            Document it = store.mongo().findOne(Query.query(Criteria.where("_id").is(e.getKey())), Document.class, "inv_items");
            BigDecimal have = available(c, e.getKey(), warehouseId), req = q3(e.getValue());
            out.add(Map.of("itemId", e.getKey(), "name", it == null ? "" : str(it.get("name")), "required", req, "available", have, "shortage", req.subtract(have).max(BigDecimal.ZERO)));
        }
        return out;
    }

    // ───────────── production orders ─────────────
    private Document mo(OpsContext.Ctx c, String id) { return store.get(c, MOS, id, "production order"); }

    private void saveMo(OpsContext.Ctx c, Document d) {
        int rev = d.getInteger("rev", 0); d.put("rev", rev + 1); d.put("updatedAt", new Date());
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), d, MOS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this order. Reload it and try again.");
    }

    private BigDecimal avgCost(OpsContext.Ctx c, String itemId, String wh) {
        Document s = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("itemId").is(itemId).and("warehouseId").is(wh)), Document.class, "inv_stock");
        return s == null ? BigDecimal.ZERO : bd(s.get("avgCost"));
    }

    public Map<String, Object> createOrder(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document bom = store.get(c, BOMS, text(b, "bomId", 80, true), "bill of materials");
        if (!"ACTIVE".equals(bom.getString("status"))) throw OpsException.conflict("BOM_NOT_ACTIVE", "Use an active bill of materials.");
        BigDecimal qty = num(b.get("quantity"), "Quantity", 3, false, true);
        String wh = text(b, "warehouseId", 80, true); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(wh)), "inv_warehouses")) throw OpsException.invalid("UNKNOWN_WAREHOUSE", "That warehouse doesn't exist.");
        LocalDate start = date(b.get("plannedStart"), "Planned start", true), end = date(b.get("plannedEnd"), "Planned end", true); if (end.isBefore(start)) throw OpsException.invalid("INVALID_RANGE", "The end can't be before the start.");
        BigDecimal per = qty.divide(bd(bom.get("outputQty")), 6, RoundingMode.HALF_UP);
        List<Document> comps = new ArrayList<>();
        for (Document l : docs(bom.get("lines"))) {
            BigDecimal std = q3(per.multiply(bd(l.get("quantity"))).multiply(BigDecimal.ONE.add(bd(l.get("scrapPercent")).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP))));
            comps.add(new Document("itemId", l.getString("itemId")).append("standardQty", dec(std)).append("stdUnitCost", dec(avgCost(c, l.getString("itemId"), wh))).append("consumed", dec(BigDecimal.ZERO)).append("consumedCost", dec(BigDecimal.ZERO)).append("reserved", dec(BigDecimal.ZERO)));
        }
        List<Document> wos = new ArrayList<>();
        for (Document o : docs(bom.get("operations"))) wos.add(new Document("seq", o.getInteger("seq")).append("workCenterId", o.getString("workCenterId")).append("name", o.getString("name")).append("subcontract", Boolean.TRUE.equals(o.getBoolean("subcontract"))).append("vendor", o.getString("vendor"))
                .append("stdMinutes", dec(bd(o.get("setupMinutes")).add(bd(o.get("runMinutesPerUnit")).multiply(qty)).setScale(2, RoundingMode.HALF_UP))).append("status", "PENDING").append("actualMinutes", dec(BigDecimal.ZERO)).append("laborMinutes", dec(BigDecimal.ZERO)).append("subcontractCost", dec(BigDecimal.ZERO)));
        String batch = text(b, "batchNo", 40, false);
        if (batch != null && store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("productItemId").is(bom.getString("productItemId")).and("batchNo").is(batch).and("status").ne("CANCELLED")), MOS)) throw OpsException.conflict("BATCH_EXISTS", "That batch number is already used for this product.");
        Document d = new Document("number", "MO-" + String.format("%05d", store.next(c, "mo"))).append("bomId", bom.getString("_id")).append("bomVersion", bom.get("version")).append("productItemId", bom.getString("productItemId")).append("quantity", dec(qty)).append("warehouseId", wh).append("plannedStart", start.toString()).append("plannedEnd", end.toString())
                .append("components", comps).append("workOrders", wos).append("status", "DRAFT").append("scrapQty", dec(BigDecimal.ZERO)).append("batchNo", batch).append("trackSerials", Boolean.TRUE.equals(b.get("trackSerials"))).append("rev", 0).append("extraCost", new ArrayList<Document>());
        store.insert(c, MOS, d);
        return orderView(c, d);
    }

    private Map<String, Object> orderView(OpsContext.Ctx c, Document d) {
        Map<String, Object> v = OpsStore.view(d);
        v.put("costing", costing(c, d)); v.put("inspections", OpsStore.views(store.list(c, INSP, Criteria.where("orderId").is(d.getString("_id")), Sort.by("createdAt"), 200)));
        return v;
    }

    public List<Map<String, Object>> orders(OpsContext.Ctx c, String status) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, MOS, status == null || status.isBlank() ? null : Criteria.where("status").is(status.toUpperCase(Locale.ROOT)), Sort.by(Sort.Direction.DESC, "createdAt"), 500)) { Map<String, Object> v = OpsStore.view(d); v.remove("components"); out.add(v); }
        return out;
    }

    public Map<String, Object> getOrder(OpsContext.Ctx c, String id) { return orderView(c, mo(c, id)); }

    /** Holds the components for the order. If any are short nothing is held and the shortages are listed. */
    public Map<String, Object> release(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = mo(c, id);
        if (!"DRAFT".equals(d.getString("status"))) throw OpsException.conflict("NOT_DRAFT", "Only a draft order can be released.");
        List<Map<String, Object>> short_ = new ArrayList<>();
        for (Document comp : docs(d.get("components"))) { BigDecimal have = available(c, comp.getString("itemId"), d.getString("warehouseId")), need = bd(comp.get("standardQty")); if (have.compareTo(need) < 0) short_.add(Map.of("itemId", comp.getString("itemId"), "needed", need, "available", have)); }
        if (!short_.isEmpty()) throw OpsException.conflict("SHORTAGE", "Some components are short. Buy or move stock first.").with("shortages", short_);
        List<Document> held = new ArrayList<>();
        try {
            for (Document comp : docs(d.get("components"))) { inventory.reserve(c, comp.getString("itemId"), d.getString("warehouseId"), bd(comp.get("standardQty")), false); comp.put("reserved", dec(bd(comp.get("standardQty")))); held.add(comp); }
        } catch (RuntimeException e) { for (Document comp : held) { try { inventory.reserve(c, comp.getString("itemId"), d.getString("warehouseId"), bd(comp.get("standardQty")), true); } catch (RuntimeException ignored) { /* best effort */ } } throw e; }
        d.put("status", "RELEASED"); d.put("releasedAt", new Date()); saveMo(c, d);
        store.audit(c, "manufacturing", "order", id, "RELEASED", null);
        return orderView(c, d);
    }

    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = mo(c, id);
        if (!Set.of("DRAFT", "RELEASED").contains(d.getString("status"))) throw OpsException.conflict("TOO_LATE", "Work has started, so the order can't be cancelled. Finish it and record the scrap.");
        for (Document comp : docs(d.get("components"))) if (bd(comp.get("consumed")).signum() > 0) throw OpsException.conflict("MATERIAL_USED", "Material has already been used.");
        for (Document comp : docs(d.get("components"))) if (bd(comp.get("reserved")).signum() > 0) { try { inventory.reserve(c, comp.getString("itemId"), d.getString("warehouseId"), bd(comp.get("reserved")), true); } catch (RuntimeException ignored) { /* already released */ } comp.put("reserved", dec(BigDecimal.ZERO)); }
        d.put("status", "CANCELLED"); saveMo(c, d);
        store.audit(c, "manufacturing", "order", id, "CANCELLED", null);
        return orderView(c, d);
    }

    /** Uses a component. Up to twice the standard quantity is accepted (the extra shows as a material variance); more is refused. */
    public Map<String, Object> consume(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id);
        if (!Set.of("RELEASED", "IN_PROGRESS").contains(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "Release the order first.");
        String item = text(b, "itemId", 80, true); BigDecimal qty = num(b.get("quantity"), "Quantity", 3, false, true);
        Document comp = docs(d.get("components")).stream().filter(x -> x.getString("itemId").equals(item)).findFirst().orElseThrow(() -> OpsException.invalid("NOT_A_COMPONENT", "That item isn't a component of this order."));
        BigDecimal after = bd(comp.get("consumed")).add(qty);
        if (after.compareTo(bd(comp.get("standardQty")).multiply(new BigDecimal("2"))) > 0) throw OpsException.conflict("OVER_CONSUMPTION", "That is more than twice the planned quantity.");
        BigDecimal fromReserve = bd(comp.get("reserved")).min(qty);
        if (fromReserve.signum() > 0) inventory.reserve(c, item, d.getString("warehouseId"), fromReserve, true);
        BigDecimal cost = avgCost(c, item, d.getString("warehouseId"));
        try { inventory.issue(c, item, d.getString("warehouseId"), qty, d.getString("number"), "Production"); }
        catch (RuntimeException e) { if (fromReserve.signum() > 0) { try { inventory.reserve(c, item, d.getString("warehouseId"), fromReserve, false); } catch (RuntimeException ignored) { /* flagged by the next count */ } } throw e; }
        comp.put("reserved", dec(bd(comp.get("reserved")).subtract(fromReserve))); comp.put("consumed", dec(after)); comp.put("consumedCost", dec(bd(comp.get("consumedCost")).add(qty.multiply(cost))));
        d.put("status", "IN_PROGRESS"); saveMo(c, d);
        return orderView(c, d);
    }

    // ───────────── work orders, scheduling ─────────────
    private Document wo(Document d, int seq) { return docs(d.get("workOrders")).stream().filter(w -> w.getInteger("seq") == seq).findFirst().orElseThrow(() -> OpsException.notFound("operation")); }

    public Map<String, Object> schedule(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id); Document w = wo(d, seq);
        if ("DONE".equals(w.getString("status"))) throw OpsException.conflict("DONE", "That operation is finished.");
        LocalDateTime from, to;
        try { from = LocalDateTime.parse(str(b.get("start"))); to = LocalDateTime.parse(str(b.get("end"))); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Use times like 2026-12-30T09:00."); }
        if (!to.isAfter(from)) throw OpsException.invalid("INVALID_RANGE", "The end must be after the start.");
        Document wc = store.get(c, WC, w.getString("workCenterId"), "work centre");
        int overlaps = 0;
        for (Document other : store.list(c, MOS, Criteria.where("status").in("RELEASED", "IN_PROGRESS", "DRAFT").and("workOrders").elemMatch(Criteria.where("workCenterId").is(w.getString("workCenterId")).and("scheduledStart").ne(null)), null, 2000))
            for (Document ow : docs(other.get("workOrders"))) {
                if (other.getString("_id").equals(id) && ow.getInteger("seq") == seq) continue;
                if (!w.getString("workCenterId").equals(ow.getString("workCenterId")) || ow.getString("scheduledStart") == null || "DONE".equals(ow.getString("status"))) continue;
                if (LocalDateTime.parse(ow.getString("scheduledStart")).isBefore(to) && LocalDateTime.parse(ow.getString("scheduledEnd")).isAfter(from)) overlaps++;
            }
        if (overlaps >= wc.getInteger("machines", 1)) throw OpsException.conflict("MACHINE_BUSY", "All " + wc.getInteger("machines", 1) + " machine(s) at " + wc.getString("name") + " are booked then.");
        w.put("scheduledStart", from.toString()); w.put("scheduledEnd", to.toString());
        saveMo(c, d);
        return orderView(c, d);
    }

    public Map<String, Object> startOp(OpsContext.Ctx c, String id, int seq) { c.requireManager(); return doStart(c, id, seq); }

    private Map<String, Object> doStart(OpsContext.Ctx c, String id, int seq) {
        Document d = mo(c, id);
        if (!Set.of("RELEASED", "IN_PROGRESS").contains(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "Release the order first.");
        Document w = wo(d, seq);
        if (!"PENDING".equals(w.getString("status"))) throw OpsException.conflict("WRONG_STATE", "That operation has already started.");
        for (Document o : docs(d.get("workOrders"))) if (o.getInteger("seq") < seq && !"DONE".equals(o.getString("status"))) throw OpsException.conflict("PREVIOUS_NOT_DONE", "Finish operation " + o.getInteger("seq") + " first.");
        w.put("status", "RUNNING"); w.put("startedAt", new Date()); d.put("status", "IN_PROGRESS"); saveMo(c, d);
        return orderView(c, d);
    }

    public Map<String, Object> finishOp(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) { c.requireManager(); return doFinish(c, id, seq, b); }

    private Map<String, Object> doFinish(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) {
        Document d = mo(c, id); Document w = wo(d, seq);
        if (!"RUNNING".equals(w.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "Start the operation first.");
        BigDecimal mins = num(b.get("actualMinutes"), "Actual minutes", 2, false, true);
        BigDecimal labor = Optional.ofNullable(num(b.get("laborMinutes"), "Labour minutes", 2, true, false)).orElse(mins);
        w.put("actualMinutes", dec(mins)); w.put("laborMinutes", dec(labor)); w.put("operator", text(b, "operator", 100, false)); w.put("status", "DONE"); w.put("finishedAt", new Date());
        if (Boolean.TRUE.equals(w.getBoolean("subcontract"))) w.put("subcontractCost", dec(Optional.ofNullable(num(b.get("subcontractCost"), "Subcontract cost", 2, true, false)).orElse(BigDecimal.ZERO)));
        saveMo(c, d);
        return orderView(c, d);
    }

    // ───────────── quality, scrap ─────────────
    public Map<String, Object> inspect(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id);
        if (!Set.of("RELEASED", "IN_PROGRESS").contains(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "The order isn't running.");
        String result = oneOf(b, "result", Set.of("PASS", "FAIL"), null);
        Document i = new Document("orderId", id).append("checkpoint", text(b, "checkpoint", 100, true)).append("result", result).append("measured", text(b, "measured", 100, false)).append("notes", text(b, "notes", 300, false)).append("inspector", c.email());
        if (result.equals("FAIL")) {
            String disp = oneOf(b, "disposition", Set.of("REWORK", "SCRAP", "ACCEPT_AS_IS"), null);
            i.append("disposition", disp);
            if (disp.equals("ACCEPT_AS_IS") && str(b.get("notes")).length() < 10) throw OpsException.invalid("REASON_REQUIRED", "Accepting a failed check as it is needs a reason in the notes (at least 10 characters).");
            if (disp.equals("SCRAP")) { BigDecimal q = num(b.get("scrapQty"), "Scrap quantity", 3, false, true); i.append("scrapQty", dec(q)); d.put("scrapQty", dec(bd(d.get("scrapQty")).add(q))); if (bd(d.get("scrapQty")).compareTo(bd(d.get("quantity"))) > 0) throw OpsException.invalid("TOO_MUCH_SCRAP", "More scrapped than the order's quantity."); }
            if (disp.equals("REWORK")) { BigDecimal m = num(b.get("reworkMinutes"), "Rework minutes", 2, false, true); i.append("reworkMinutes", dec(m)); d.put("reworkMinutes", dec(bd(d.get("reworkMinutes")).add(m))); }
        }
        saveMo(c, d);
        store.insert(c, INSP, i);
        return orderView(c, d);
    }

    public Map<String, Object> addCost(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id);
        if (Set.of("DONE", "CANCELLED").contains(d.getString("status"))) throw OpsException.conflict("CLOSED", "The order is closed.");
        List<Document> extra = new ArrayList<>(docs(d.get("extraCost")));
        extra.add(new Document("label", text(b, "label", 100, true)).append("amount", dec(num(b.get("amount"), "Amount", 2, false, true))).append("by", c.email()));
        d.put("extraCost", extra); saveMo(c, d);
        return orderView(c, d);
    }

    // ───────────── costing ─────────────
    Map<String, Object> costing(OpsContext.Ctx c, Document d) {
        BigDecimal material = BigDecimal.ZERO, stdMaterial = BigDecimal.ZERO, labor = BigDecimal.ZERO, machine = BigDecimal.ZERO, overhead = BigDecimal.ZERO, sub = BigDecimal.ZERO, stdOps = BigDecimal.ZERO, extra = BigDecimal.ZERO;
        for (Document comp : docs(d.get("components"))) { material = material.add(bd(comp.get("consumedCost"))); stdMaterial = stdMaterial.add(bd(comp.get("standardQty")).multiply(bd(comp.get("stdUnitCost")))); }
        for (Document w : docs(d.get("workOrders"))) {
            Document wc = store.mongo().findOne(Query.query(Criteria.where("_id").is(w.getString("workCenterId"))), Document.class, WC); if (wc == null) continue;
            BigDecimal l = bd(w.get("laborMinutes")).divide(new BigDecimal("60"), 6, RoundingMode.HALF_UP).multiply(bd(wc.get("laborCostPerHour"))), m = bd(w.get("actualMinutes")).divide(new BigDecimal("60"), 6, RoundingMode.HALF_UP).multiply(bd(wc.get("machineCostPerHour")));
            labor = labor.add(l); machine = machine.add(m); overhead = overhead.add(l.add(m).multiply(bd(wc.get("overheadPercent"))).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP)); sub = sub.add(bd(w.get("subcontractCost")));
            BigDecimal std = bd(w.get("stdMinutes")).divide(new BigDecimal("60"), 6, RoundingMode.HALF_UP); stdOps = stdOps.add(std.multiply(bd(wc.get("laborCostPerHour")).add(bd(wc.get("machineCostPerHour")))).multiply(BigDecimal.ONE.add(bd(wc.get("overheadPercent")).divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP))));
        }
        for (Document e : docs(d.get("extraCost"))) extra = extra.add(bd(e.get("amount")));
        BigDecimal total = material.add(labor).add(machine).add(overhead).add(sub).add(extra), good = bd(d.get("quantity")).subtract(bd(d.get("scrapQty")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("material", m2(material)); out.put("labor", m2(labor)); out.put("machine", m2(machine)); out.put("overhead", m2(overhead)); out.put("subcontract", m2(sub)); out.put("other", m2(extra)); out.put("total", m2(total));
        out.put("goodQuantity", good); out.put("unitCost", good.signum() > 0 ? total.divide(good, 4, RoundingMode.HALF_UP) : null);
        out.put("materialVariance", m2(material.subtract(stdMaterial))); out.put("timeVariance", m2(labor.add(machine).add(overhead).subtract(stdOps)));
        return out;
    }

    /** Finishes the order: all operations done, no failed check left undecided; finished goods go into stock at the real unit cost. */
    public Map<String, Object> complete(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id);
        if (!"IN_PROGRESS".equals(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "Only an order in progress can be completed.");
        for (Document w : docs(d.get("workOrders"))) if (!"DONE".equals(w.getString("status"))) throw OpsException.conflict("OPERATIONS_OPEN", "Operation " + w.getInteger("seq") + " isn't finished.");
        BigDecimal good = bd(d.get("quantity")).subtract(bd(d.get("scrapQty"))); if (good.signum() <= 0) throw OpsException.conflict("NOTHING_GOOD", "Nothing good was made. Cancel or adjust the scrap.");
        if (Boolean.TRUE.equals(d.getBoolean("trackSerials"))) {
            List<String> serials = new ArrayList<>(); for (Object o : (b.get("serials") instanceof List<?> l ? l : List.of())) serials.add(str(o));
            if (new HashSet<>(serials).size() != serials.size() || serials.size() != good.intValue() || good.stripTrailingZeros().scale() > 0) throw OpsException.invalid("SERIALS_MISMATCH", "Give exactly " + good.intValue() + " different serial numbers.");
            List<String> added = new ArrayList<>();
            try { for (String s : serials) { if (s.isEmpty() || s.length() > 60) throw OpsException.invalid("INVALID_SERIAL", "A serial number is 1 to 60 characters."); store.insert(c, SERIALS, new Document("_id", c.org() + ":" + d.getString("productItemId") + ":" + s).append("serial", s).append("productItemId", d.getString("productItemId")).append("orderId", id)); added.add(s); } }
            catch (DuplicateKeyException e) { for (String s : added) store.delete(c, SERIALS, c.org() + ":" + d.getString("productItemId") + ":" + s); throw OpsException.conflict("SERIAL_EXISTS", "One of those serial numbers is already used."); }
            catch (OpsException e) { for (String s : added) store.delete(c, SERIALS, c.org() + ":" + d.getString("productItemId") + ":" + s); throw e; }
            d.put("serials", serials);
        }
        Map<String, Object> cost = costing(c, d);
        BigDecimal unit = cost.get("unitCost") == null ? BigDecimal.ZERO : ((BigDecimal) cost.get("unitCost"));
        for (Document comp : docs(d.get("components"))) if (bd(comp.get("reserved")).signum() > 0) { try { inventory.reserve(c, comp.getString("itemId"), d.getString("warehouseId"), bd(comp.get("reserved")), true); } catch (RuntimeException ignored) { /* already released */ } comp.put("reserved", dec(BigDecimal.ZERO)); }
        inventory.receive(c, d.getString("productItemId"), d.getString("warehouseId"), good, unit, d.getString("number"), "Production" + (d.getString("batchNo") == null ? "" : " batch " + d.getString("batchNo")));
        d.put("status", "DONE"); d.put("completedAt", new Date()); d.put("finalCost", cost);
        saveMo(c, d);
        store.audit(c, "manufacturing", "order", id, "COMPLETED", good.toPlainString() + " at " + unit.toPlainString());
        return orderView(c, d);
    }

    // ───────────── capacity, maintenance, analytics ─────────────
    public List<Map<String, Object>> capacity(OpsContext.Ctx c, String from, String to) {
        LocalDate f = date(from, "From", true), t = date(to, "To", true); if (t.isBefore(f) || ChronoUnit.DAYS.between(f, t) > 120) throw OpsException.invalid("INVALID_RANGE", "Choose a range of up to 120 days.");
        long days = 0; for (LocalDate x = f; !x.isAfter(t); x = x.plusDays(1)) if (x.getDayOfWeek() != DayOfWeek.SATURDAY && x.getDayOfWeek() != DayOfWeek.SUNDAY) days++;
        Map<String, BigDecimal> load = new HashMap<>();
        for (Document m : store.list(c, MOS, Criteria.where("status").in("DRAFT", "RELEASED", "IN_PROGRESS"), null, 5000))
            for (Document w : docs(m.get("workOrders"))) {
                if ("DONE".equals(w.getString("status"))) continue;
                String when = w.getString("scheduledStart") != null ? w.getString("scheduledStart").substring(0, 10) : m.getString("plannedStart");
                if (when.compareTo(f.toString()) >= 0 && when.compareTo(t.toString()) <= 0) load.merge(w.getString("workCenterId"), bd(w.get("stdMinutes")), BigDecimal::add);
            }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document wc : store.list(c, WC, null, Sort.by("code"), 200)) {
            BigDecimal cap = bd(wc.get("hoursPerDay")).multiply(BigDecimal.valueOf(wc.getInteger("machines", 1))).multiply(BigDecimal.valueOf(days)).multiply(new BigDecimal("60")), l = load.getOrDefault(wc.getString("_id"), BigDecimal.ZERO);
            out.add(Map.of("id", wc.getString("_id"), "code", wc.getString("code"), "name", wc.getString("name"), "capacityMinutes", cap, "loadMinutes", l, "loadPercent", cap.signum() == 0 ? BigDecimal.ZERO : l.multiply(new BigDecimal("100")).divide(cap, 1, RoundingMode.HALF_UP), "overloaded", l.compareTo(cap) > 0));
        }
        return out;
    }

    public List<Map<String, Object>> maintenanceDue(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document wc : store.list(c, WC, Criteria.where("pmEveryDays").ne(null), null, 200)) {
            LocalDate last = wc.getString("lastPmOn") == null ? wc.get("createdAt") instanceof Date cd ? cd.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate() : LocalDate.now() : LocalDate.parse(wc.getString("lastPmOn"));
            LocalDate due = last.plusDays(wc.getInteger("pmEveryDays"));
            if (!due.isAfter(LocalDate.now().plusDays(14))) out.add(Map.of("id", wc.getString("_id"), "code", wc.getString("code"), "name", wc.getString("name"), "dueOn", due.toString(), "overdue", due.isBefore(LocalDate.now())));
        }
        return out;
    }

    public Map<String, Object> doMaintenance(OpsContext.Ctx c, String wcId, Map<String, Object> b) {
        c.requireManager();
        Document wc = store.get(c, WC, wcId, "work centre");
        store.insert(c, PM, new Document("workCenterId", wcId).append("note", text(b, "note", 300, false)).append("cost", dec(Optional.ofNullable(num(b.get("cost"), "Cost", 2, true, false)).orElse(BigDecimal.ZERO))));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(wcId).and("organizationId").is(c.org())), new Update().set("lastPmOn", LocalDate.now().toString()), WC);
        store.audit(c, "manufacturing", "workcenter", wcId, "MAINTAINED", wc.getString("code"));
        return Map.of("ok", true);
    }

    // ───────────── shop-floor terminal ─────────────
    /**
     * What an operator at a work centre can work on now: operations of released or running orders at that centre whose earlier operations are done,
     * that are not sent out to a supplier. Anyone in the workspace who may use manufacturing can start and finish these; nothing else is exposed.
     */
    public List<Map<String, Object>> terminalQueue(OpsContext.Ctx c, String workCenterId) {
        Document wc = store.get(c, WC, workCenterId, "work centre");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, MOS, Criteria.where("status").in("RELEASED", "IN_PROGRESS"), Sort.by("createdAt"), 500)) {
            boolean earlierDone = true;
            for (Document w : docs(d.get("workOrders"))) {
                boolean mine = workCenterId.equals(w.getString("workCenterId")) && !Boolean.TRUE.equals(w.getBoolean("subcontract")) && Set.of("PENDING", "RUNNING").contains(w.getString("status"));
                if (mine && earlierDone) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("orderId", d.getString("_id")); m.put("number", d.getString("number")); m.put("seq", w.getInteger("seq")); m.put("operation", w.getString("name")); m.put("quantity", bd(d.get("quantity")));
                    m.put("status", w.getString("status")); m.put("standardMinutes", bd(w.get("stdMinutes"))); m.put("scheduledStart", w.getString("scheduledStart")); m.put("startedAt", w.get("startedAt")); m.put("operator", w.getString("operator"));
                    m.put("workCenter", wc.getString("name"));
                    out.add(m);
                }
                if (!"DONE".equals(w.getString("status"))) earlierDone = false;
            }
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> m.get("scheduledStart") == null ? "9999" : (String) m.get("scheduledStart")).thenComparing(m -> String.valueOf(m.get("number"))));
        return out;
    }

    public Map<String, Object> terminalStart(OpsContext.Ctx c, String id, int seq) { return terminalStart(c, id, seq, null); }

    /** {@code who}: the operator signed in with badge and PIN, if any. Their name and id are recorded together with the terminal login. */
    public Map<String, Object> terminalStart(OpsContext.Ctx c, String id, int seq, Document who) {
        Document w = wo(mo(c, id), seq);
        if (Boolean.TRUE.equals(w.getBoolean("subcontract"))) throw OpsException.conflict("SUBCONTRACTED", "That operation is done by a supplier. Send it out instead.");
        Map<String, Object> r = doStart(c, id, seq);
        Document d = mo(c, id); Document ww = wo(d, seq); stamp(ww, c, who); saveMo(c, d);
        return orderView(c, d);
    }

    /** The operator reports the finish; if no time is given it is the time since the start, rounded up to the minute. The operator is the person signed in. */
    public Map<String, Object> terminalFinish(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) { return terminalFinish(c, id, seq, b, null); }

    private static void stamp(Document w, OpsContext.Ctx c, Document who) {
        w.put("operator", who == null ? c.email() : who.getString("name")); w.put("terminalUser", c.email());
        if (who != null) w.put("operatorId", who.getString("_id"));
    }

    public Map<String, Object> terminalFinish(OpsContext.Ctx c, String id, int seq, Map<String, Object> b, Document who) {
        Document d = mo(c, id); Document w = wo(d, seq);
        if (Boolean.TRUE.equals(w.getBoolean("subcontract"))) throw OpsException.conflict("SUBCONTRACTED", "That operation is done by a supplier. Receive it back instead.");
        Map<String, Object> in = new HashMap<>(b == null ? Map.of() : b);
        if (str(in.get("actualMinutes")).isEmpty()) {
            if (!(w.get("startedAt") instanceof Date started)) throw OpsException.conflict("NOT_RUNNING", "Start the operation first.");
            long mins = Math.max(1, (long) Math.ceil((System.currentTimeMillis() - started.getTime()) / 60000.0));
            in.put("actualMinutes", String.valueOf(mins));
        }
        in.put("operator", who == null ? c.email() : who.getString("name"));
        Map<String, Object> res = doFinish(c, id, seq, in);
        Document d2 = mo(c, id); Document w2 = wo(d2, seq); stamp(w2, c, who); saveMo(c, d2);
        return res;
    }

    // ───────────── subcontracting ─────────────
    /** Sends a subcontract operation to its supplier: records the purchase order (checked in Procurement), the quantity sent and when it should be back. */
    public Map<String, Object> sendOut(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id);
        if (!Set.of("RELEASED", "IN_PROGRESS").contains(d.getString("status"))) throw OpsException.conflict("NOT_RUNNING", "Release the order first.");
        Document w = wo(d, seq);
        if (!Boolean.TRUE.equals(w.getBoolean("subcontract"))) throw OpsException.conflict("NOT_SUBCONTRACT", "That operation is done in house.");
        if (!"PENDING".equals(w.getString("status"))) throw OpsException.conflict("WRONG_STATE", "That operation has already been sent out or finished.");
        for (Document o : docs(d.get("workOrders"))) if (o.getInteger("seq") < seq && !"DONE".equals(o.getString("status"))) throw OpsException.conflict("PREVIOUS_NOT_DONE", "Finish operation " + o.getInteger("seq") + " first.");
        String po = Optional.ofNullable(text(b, "poNumber", 40, false)).orElse("");
        sub.checkPo(c, po, w.getString("vendor"));
        BigDecimal good = bd(d.get("quantity")).subtract(bd(d.get("scrapQty")));
        BigDecimal qty = Optional.ofNullable(num(b.get("quantity"), "Quantity sent", 3, false, false)).orElse(good);
        if (qty.compareTo(good) > 0) throw OpsException.invalid("MORE_THAN_MADE", "Only " + good.toPlainString() + " good unit(s) are on this order.");
        if (qty.compareTo(good) < 0) throw OpsException.invalid("SEND_ALL", "Send all " + good.toPlainString() + " good unit(s); the operation is done on the whole order.");
        LocalDate back = date(b.get("expectedBack"), "Expected back", true);
        w.put("status", "AT_SUPPLIER"); w.put("sentAt", new Date()); w.put("sentBy", c.email()); w.put("sentQty", dec(qty)); w.put("expectedBack", back.toString()); w.put("poNumber", po.isEmpty() ? null : po);
        d.put("status", "IN_PROGRESS");
        saveMo(c, d);
        store.audit(c, "manufacturing", "order", id, "SENT_OUT", w.getString("vendor"));
        return orderView(c, d);
    }

    /**
     * Takes work back from the supplier, in as many deliveries as needed. The operation stays with the supplier until everything sent has come back,
     * or a manager closes it short: the missing units are then written off as scrap, so finished stock and unit cost reflect what really exists.
     * Each delivery's charge is added to the operation's subcontract cost.
     */
    public Map<String, Object> receiveBack(OpsContext.Ctx c, String id, int seq, Map<String, Object> b) {
        c.requireManager();
        Document d = mo(c, id); Document w = wo(d, seq);
        if (!"AT_SUPPLIER".equals(w.getString("status"))) throw OpsException.conflict("NOT_AT_SUPPLIER", "That operation hasn't been sent out.");
        BigDecimal got = num(b.get("quantity"), "Quantity received", 3, true, true), cost = num(b.get("cost"), "Supplier charge", 2, true, true);
        BigDecimal sent = bd(w.get("sentQty")), before = bd(w.get("receivedQty")), total = before.add(got);
        if (total.compareTo(sent) > 0) throw OpsException.invalid("MORE_THAN_SENT", "More came back than was sent (" + sent.toPlainString() + " sent, " + before.toPlainString() + " already back).");
        boolean closeShort = Boolean.parseBoolean(str(b.get("closeShort")));
        if (got.signum() == 0 && cost.signum() == 0 && !closeShort) throw OpsException.invalid("NOTHING_RECEIVED", "Enter what came back or the charge.");
        if (cost.signum() > 0) sub.checkCharge(c, w, cost, str(b.get("overPoReason")));
        if ((total.compareTo(sent) == 0 || closeShort) && sub.anyOutstanding(c, id, seq)) throw OpsException.conflict("MATERIAL_AT_SUPPLIER", "Material is still at the supplier for this operation. Return it or scrap it first.");
        w.put("receivedQty", dec(total)); w.put("subcontractCost", dec(bd(w.get("subcontractCost")).add(cost)));
        BigDecimal missing = sent.subtract(total);
        if (missing.signum() == 0 || closeShort) {
            if (missing.signum() > 0) {
                if (str(b.get("reason")).length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Say why the missing units are written off (5+ characters).");
                BigDecimal scrap = bd(d.get("scrapQty")).add(missing);
                if (scrap.compareTo(bd(d.get("quantity"))) > 0) throw OpsException.invalid("TOO_MUCH_SCRAP", "That is more than the order quantity.");
                d.put("scrapQty", dec(scrap)); w.put("shortReason", str(b.get("reason")));
            }
            w.put("status", "DONE"); w.put("receivedAt", new Date()); w.put("finishedAt", new Date()); w.put("shortBy", dec(missing));
        }
        saveMo(c, d);
        store.audit(c, "manufacturing", "order", id, "RECEIVED_BACK", w.getString("vendor") + " " + got.toPlainString());
        return orderView(c, d);
    }

    /** Operations that are with suppliers, soonest due first, and whether each is late. */
    public List<Map<String, Object>> atSuppliers(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        String today = LocalDate.now().toString();
        for (Document d : store.list(c, MOS, Criteria.where("status").in("RELEASED", "IN_PROGRESS"), Sort.by("createdAt"), 500))
            for (Document w : docs(d.get("workOrders")))
                if ("AT_SUPPLIER".equals(w.getString("status"))) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("orderId", d.getString("_id")); m.put("number", d.getString("number")); m.put("seq", w.getInteger("seq")); m.put("operation", w.getString("name")); m.put("vendor", w.getString("vendor")); m.put("poNumber", w.getString("poNumber"));
                    m.put("sentQty", bd(w.get("sentQty"))); m.put("expectedBack", w.getString("expectedBack")); m.put("late", w.getString("expectedBack") != null && w.getString("expectedBack").compareTo(today) < 0);
                    out.add(m);
                }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("expectedBack"))));
        return out;
    }

    // ───────────── rate setup help ─────────────
    /**
     * Works out the three rates a work centre needs from the figures a finance person has to hand, and shows each step of the sum so it can be checked.
     * Labour per hour = (yearly pay and on-costs) / (people x productive hours a year). Machine per hour = (yearly depreciation, upkeep, energy and space) / (machines x productive hours).
     * Overhead % = yearly shared overhead / (yearly labour + machine cost). Nothing is saved here: the manager copies the result into the work centre.
     */
    public Map<String, Object> rateHelp(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        BigDecimal people = num(b.get("people"), "People", 2, false, true), machines = num(b.get("machines"), "Machines", 2, false, true);
        BigDecimal hoursYear = num(b.get("hoursPerYear"), "Hours per person per year", 2, false, true), machineHoursYear = num(b.get("machineHoursPerYear"), "Hours per machine per year", 2, false, true), utilisation = num(b.get("utilisationPercent"), "Utilisation %", 2, false, true);
        if (utilisation.compareTo(new BigDecimal("100")) > 0) throw OpsException.invalid("INVALID_PERCENT", "Utilisation can't be above 100%.");
        BigDecimal pay = Optional.ofNullable(num(b.get("yearlyPayAndOnCosts"), "Yearly pay and on-costs", 2, true, false)).orElse(BigDecimal.ZERO);
        BigDecimal machineCosts = Optional.ofNullable(num(b.get("yearlyMachineCosts"), "Yearly machine costs", 2, true, false)).orElse(BigDecimal.ZERO);
        BigDecimal overheadYear = Optional.ofNullable(num(b.get("yearlyOverhead"), "Yearly overhead", 2, true, false)).orElse(BigDecimal.ZERO);
        BigDecimal factor = utilisation.divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP);
        BigDecimal labourHours = people.multiply(hoursYear).multiply(factor), machineHours = machines.multiply(machineHoursYear).multiply(factor);
        BigDecimal labour = pay.signum() == 0 ? BigDecimal.ZERO : pay.divide(labourHours, 2, RoundingMode.HALF_UP);
        BigDecimal machine = machineCosts.signum() == 0 ? BigDecimal.ZERO : machineCosts.divide(machineHours, 2, RoundingMode.HALF_UP);
        BigDecimal base = pay.add(machineCosts);
        BigDecimal overhead = base.signum() == 0 ? BigDecimal.ZERO : overheadYear.multiply(new BigDecimal("100")).divide(base, 2, RoundingMode.HALF_UP);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("laborCostPerHour", labour); out.put("machineCostPerHour", machine); out.put("overheadPercent", overhead);
        out.put("steps", List.of("Productive hours: " + people.stripTrailingZeros().toPlainString() + " person(s) x " + hoursYear.stripTrailingZeros().toPlainString() + " h x " + utilisation.stripTrailingZeros().toPlainString() + "% = " + labourHours.setScale(1, RoundingMode.HALF_UP) + " h of labour; " + machines.stripTrailingZeros().toPlainString() + " machine(s) x " + machineHoursYear.stripTrailingZeros().toPlainString() + " h x " + utilisation.stripTrailingZeros().toPlainString() + "% = " + machineHours.setScale(1, RoundingMode.HALF_UP) + " h of machine time a year",
                "Labour rate: " + pay.toPlainString() + " / " + labourHours.setScale(1, RoundingMode.HALF_UP) + " h = " + labour,
                "Machine rate: " + machineCosts.toPlainString() + " / " + machineHours.setScale(1, RoundingMode.HALF_UP) + " h = " + machine,
                "Overhead: " + overheadYear.toPlainString() + " / (" + base.toPlainString() + ") = " + overhead + "%"));
        out.put("note", "Use the same currency as your books. These are suggestions to copy into the work centre; nothing has been changed.");
        return out;
    }

    public Map<String, Object> analytics(OpsContext.Ctx c) {
        Map<String, BigDecimal> good = new TreeMap<>(), cost = new TreeMap<>(); BigDecimal made = BigDecimal.ZERO, scrap = BigDecimal.ZERO; int done = 0, onTime = 0;
        for (Document d : store.list(c, MOS, Criteria.where("status").is("DONE"), null, 5000)) {
            done++; BigDecimal g = bd(d.get("quantity")).subtract(bd(d.get("scrapQty"))); made = made.add(bd(d.get("quantity"))); scrap = scrap.add(bd(d.get("scrapQty")));
            good.merge(d.getString("productItemId"), g, BigDecimal::add); Document fc = d.get("finalCost", Document.class); if (fc != null) cost.merge(d.getString("productItemId"), bd(fc.get("total")), BigDecimal::add);
            if (d.get("completedAt") instanceof Date cd && !cd.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate().isAfter(LocalDate.parse(d.getString("plannedEnd")))) onTime++;
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("completedOrders", done); out.put("onTimePercent", done == 0 ? null : BigDecimal.valueOf(onTime * 100L).divide(BigDecimal.valueOf(done), 1, RoundingMode.HALF_UP));
        out.put("scrapPercent", made.signum() == 0 ? null : scrap.multiply(new BigDecimal("100")).divide(made, 2, RoundingMode.HALF_UP)); out.put("goodByProduct", good); out.put("costByProduct", cost);
        return out;
    }
}
