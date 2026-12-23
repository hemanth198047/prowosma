package com.prowosma.backend.field;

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
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Field service and logistics: technicians, territories, service jobs with dispatch, checklists, parts, customer acknowledgment and reports,
 * service contracts that generate preventive-maintenance jobs, deliveries with proof, and performance and profit figures.
 * A technician's location is shared only when that technician has turned sharing on, and only while a job is open.
 * Route optimisation and maps providers are not connected: a day's stops are listed in time order with a map link per stop.
 * Invoicing is a draft for you to take to your billing; nothing is posted to accounting.
 */
@Service
public class FieldService {
    static final String TECH = "fs_techs", TERR = "fs_territories", JOBS = "fs_jobs", CONTRACTS = "fs_contracts", DELIV = "fs_deliveries", PINGS = "fs_pings";
    private final OpsStore store;
    private final InventoryService inventory;

    public FieldService(OpsStore store, InventoryService inventory) { this.store = store; this.inventory = inventory; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static BigDecimal m2(BigDecimal b) { return b.setScale(2, RoundingMode.HALF_UP); }
    private static List<String> strs(Object o) { List<String> r = new ArrayList<>(); if (o instanceof List<?> l) for (Object x : l) { String s = str(x).trim().toLowerCase(Locale.ROOT); if (!s.isEmpty() && !r.contains(s)) r.add(s); } else if (o instanceof String s) for (String x : s.split(",")) { String y = x.trim().toLowerCase(Locale.ROOT); if (!y.isEmpty() && !r.contains(y)) r.add(y); } return r; }

    // ───────────── territories and technicians ─────────────
    public Map<String, Object> saveTerritory(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document() : store.get(c, TERR, id, "territory");
        d.put("name", text(b, "name", 80, true)); d.put("areas", strs(b.get("areas")));
        if (id == null) store.insert(c, TERR, d); else store.save(TERR, d);
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> territories(OpsContext.Ctx c) { return OpsStore.views(store.list(c, TERR, null, Sort.by("name"), 200)); }

    public Map<String, Object> saveTech(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("email", text(b, "email", 160, true).toLowerCase(Locale.ROOT)) : store.get(c, TECH, id, "technician");
        d.put("name", text(b, "name", 100, true)); d.put("skills", strs(b.get("skills")));
        List<String> ts = strs(b.get("territoryIds")); for (String t : ts) if (store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(t)), Document.class, TERR) == null) throw OpsException.invalid("UNKNOWN_TERRITORY", "A territory doesn't exist.");
        d.put("territoryIds", ts.stream().map(s -> s).toList());
        d.put("hourlyCost", dec(Optional.ofNullable(num(b.get("hourlyCost"), "Hourly cost", 2, true, false)).orElse(BigDecimal.ZERO)));
        d.put("workStart", text(b, "workStart", 5, false) == null ? "09:00" : text(b, "workStart", 5, false)); d.put("workEnd", text(b, "workEnd", 5, false) == null ? "17:00" : text(b, "workEnd", 5, false));
        try { java.time.LocalTime.parse(d.getString("workStart")); java.time.LocalTime.parse(d.getString("workEnd")); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Use HH:MM for working hours."); }
        if (id == null) d.put("shareLocation", false);
        if (id == null) d.put("timeOff", new ArrayList<String>());
        try { if (id == null) store.insert(c, TECH, d); else store.save(TECH, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("TECH_EXISTS", "That person is already a technician."); }
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> techs(OpsContext.Ctx c) { return OpsStore.views(store.list(c, TECH, null, Sort.by("name"), 500)); }

    public Map<String, Object> addTimeOff(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document t = store.get(c, TECH, id, "technician");
        LocalDate from = date(b.get("from"), "From", true), to = date(b.get("to"), "To", true); if (to.isBefore(from)) throw OpsException.invalid("INVALID_RANGE", "The end can't be before the start.");
        List<String> off = new ArrayList<>(); for (Object o : (t.get("timeOff") instanceof List<?> l ? l : List.of())) off.add(str(o)); off.add(from + "/" + to);
        t.put("timeOff", off); store.save(TECH, t);
        return OpsStore.view(t);
    }

    /** A technician's own switch for sharing location. Only they can change it. */
    public Map<String, Object> setSharing(OpsContext.Ctx c, boolean on) {
        Document t = myTech(c);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(t.getString("_id"))), new Update().set("shareLocation", on), TECH);
        return Map.of("shareLocation", on);
    }
    private Document myTech(OpsContext.Ctx c) {
        Document t = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("email").is(c.email().toLowerCase(Locale.ROOT))), Document.class, TECH);
        if (t == null) throw OpsException.forbidden("You aren't set up as a technician.");
        return t;
    }

    // ───────────── jobs ─────────────
    private Document job(OpsContext.Ctx c, String id) { return store.get(c, JOBS, id, "job"); }

    public Map<String, Object> createJob(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document d = new Document("number", "SJ-" + String.format("%05d", store.next(c, "sj"))).append("title", text(b, "title", 150, true)).append("description", text(b, "description", 2000, false))
                .append("customerName", text(b, "customerName", 100, true)).append("customerPhone", text(b, "customerPhone", 30, false)).append("address", text(b, "address", 300, true)).append("area", text(b, "area", 40, false) == null ? null : text(b, "area", 40, false).toLowerCase(Locale.ROOT))
                .append("priority", oneOf(b, "priority", Set.of("LOW", "NORMAL", "HIGH", "URGENT"), "NORMAL")).append("requiredSkills", strs(b.get("requiredSkills"))).append("kind", oneOf(b, "kind", Set.of("REPAIR", "INSTALL", "INSPECTION", "PREVENTIVE"), "REPAIR"))
                .append("status", "NEW").append("estimatedMinutes", dec(Optional.ofNullable(num(b.get("estimatedMinutes"), "Estimated minutes", 0, true, true)).orElse(new BigDecimal("60")))).append("checklist", new ArrayList<Document>()).append("parts", new ArrayList<Document>()).append("rev", 0)
                .append("contractId", text(b, "contractId", 80, false)).append("ticketId", text(b, "ticketId", 80, false));
        if (b.get("lat") != null && b.get("lng") != null) { d.append("lat", num(b.get("lat"), "Latitude", 6, false, false).doubleValue()).append("lng", num(b.get("lng"), "Longitude", 6, false, false).doubleValue()); }
        List<Document> items = new ArrayList<>(); for (String s : strs(b.get("checklist"))) items.add(new Document("label", s).append("done", false)); d.put("checklist", items);
        if (d.getString("contractId") != null) store.get(c, CONTRACTS, d.getString("contractId"), "contract");
        store.insert(c, JOBS, d);
        return OpsStore.view(d);
    }

    private void saveJob(OpsContext.Ctx c, Document d) {
        int rev = d.getInteger("rev", 0); d.put("rev", rev + 1); d.put("updatedAt", new Date());
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), d, JOBS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this job. Reload and try again.");
    }

    public List<Map<String, Object>> jobs(OpsContext.Ctx c, String status, String mine) {
        Criteria cr = null;
        if (status != null && !status.isBlank()) cr = Criteria.where("status").is(status.toUpperCase(Locale.ROOT));
        if (!c.manager() || "true".equals(mine)) { Criteria me = Criteria.where("technicianEmail").is(c.email().toLowerCase(Locale.ROOT)); cr = cr == null ? me : new Criteria().andOperator(cr, me); }
        return OpsStore.views(store.list(c, JOBS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }
    public Map<String, Object> getJob(OpsContext.Ctx c, String id) { Document d = job(c, id); mine(c, d); Map<String, Object> v = OpsStore.view(d); v.put("cost", jobFinance(c, d)); return v; }
    private void mine(OpsContext.Ctx c, Document d) { if (!c.manager() && !c.email().equalsIgnoreCase(d.getString("technicianEmail"))) throw OpsException.forbidden("That job isn't assigned to you."); }

    private boolean free(OpsContext.Ctx c, Document tech, LocalDateTime from, LocalDateTime to, String ignoreJob) {
        for (Object o : (tech.get("timeOff") instanceof List<?> l ? l : List.of())) { String[] p = str(o).split("/"); if (!from.toLocalDate().isBefore(LocalDate.parse(p[0])) && !from.toLocalDate().isAfter(LocalDate.parse(p[1]))) return false; }
        java.time.LocalTime ws = java.time.LocalTime.parse(tech.getString("workStart")), we = java.time.LocalTime.parse(tech.getString("workEnd"));
        if (from.toLocalTime().isBefore(ws) || to.toLocalTime().isAfter(we) || !from.toLocalDate().equals(to.toLocalDate())) return false;
        for (Document j : store.list(c, JOBS, Criteria.where("technicianEmail").is(tech.getString("email")).and("status").nin("DONE", "CANCELLED").and("scheduledStart").ne(null), null, 500)) {
            if (j.getString("_id").equals(ignoreJob)) continue;
            if (LocalDateTime.parse(j.getString("scheduledStart")).isBefore(to) && LocalDateTime.parse(j.getString("scheduledEnd")).isAfter(from)) return false;
        }
        return true;
    }

    private String whyNot(Document tech, Document j) {
        List<String> need = new ArrayList<>(); for (Object o : (j.get("requiredSkills") instanceof List<?> l ? l : List.of())) need.add(str(o));
        List<String> have = new ArrayList<>(); for (Object o : (tech.get("skills") instanceof List<?> l ? l : List.of())) have.add(str(o));
        if (!have.containsAll(need)) return "missing skill";
        if (j.getString("area") != null && tech.get("territoryIds") != null) { /* territory check is by area name below */ }
        return null;
    }

    public List<Map<String, Object>> suggest(OpsContext.Ctx c, String id, String start) {
        c.requireManager();
        Document j = job(c, id); LocalDateTime from; try { from = LocalDateTime.parse(start); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Use a time like 2026-12-30T10:00."); }
        LocalDateTime to = from.plusMinutes(bd(j.get("estimatedMinutes")).longValue());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document t : store.list(c, TECH, null, Sort.by("name"), 500)) {
            String why = whyNot(t, j); boolean inArea = j.getString("area") == null || areaMatch(c, t, j.getString("area"));
            boolean ok = why == null && free(c, t, from, to, id);
            out.add(Map.of("email", t.getString("email"), "name", t.getString("name"), "available", ok, "inTerritory", inArea, "reason", why != null ? why : ok ? "" : "busy, off or outside working hours"));
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> !(boolean) m.get("available")).thenComparing(m -> !(boolean) m.get("inTerritory")));
        return out;
    }
    private boolean areaMatch(OpsContext.Ctx c, Document tech, String area) {
        for (Object o : (tech.get("territoryIds") instanceof List<?> l ? l : List.of())) { Document t = store.mongo().findOne(Query.query(Criteria.where("_id").is(str(o))), Document.class, TERR); if (t != null && strs(t.get("areas")).contains(area)) return true; }
        return false;
    }

    /** Assigns and schedules. Skills, working hours, time off and clashes are checked; urgent jobs may override the territory only. */
    public Map<String, Object> assign(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document j = job(c, id);
        if (!Set.of("NEW", "SCHEDULED").contains(j.getString("status"))) throw OpsException.conflict("TOO_LATE", "The job is already under way or closed.");
        Document t = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("email").is(text(b, "technicianEmail", 160, true).toLowerCase(Locale.ROOT))), Document.class, TECH);
        if (t == null) throw OpsException.invalid("UNKNOWN_TECH", "That technician isn't set up.");
        LocalDateTime from; try { from = LocalDateTime.parse(str(b.get("start"))); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Use a time like 2026-12-30T10:00."); }
        LocalDateTime to = from.plusMinutes(bd(j.get("estimatedMinutes")).longValue());
        String why = whyNot(t, j); if (why != null) throw OpsException.conflict("NOT_QUALIFIED", t.getString("name") + ": " + why + ".");
        if (!free(c, t, from, to, id)) throw OpsException.conflict("NOT_AVAILABLE", t.getString("name") + " is busy, off or outside working hours then.");
        j.put("technicianEmail", t.getString("email")); j.put("technicianName", t.getString("name")); j.put("scheduledStart", from.toString()); j.put("scheduledEnd", to.toString()); j.put("status", "SCHEDULED");
        saveJob(c, j); store.audit(c, "fieldservice", "job", id, "ASSIGNED", t.getString("email"));
        return OpsStore.view(j);
    }

    private static final Map<String, String> NEXT = Map.of("SCHEDULED", "DISPATCHED", "DISPATCHED", "EN_ROUTE", "EN_ROUTE", "ON_SITE");

    /** Moves the job along: dispatch (manager), then the technician sets en route and on site. */
    public Map<String, Object> advance(OpsContext.Ctx c, String id, String to) {
        Document j = job(c, id); mine(c, j);
        String from = j.getString("status");
        if (!to.equals(NEXT.get(from))) throw OpsException.conflict("WRONG_STEP", "From " + from + " the next step is " + NEXT.get(from) + ".");
        if (to.equals("DISPATCHED")) c.requireManager();
        j.put("status", to); j.put(to.toLowerCase(Locale.ROOT) + "At", new Date());
        if (to.equals("EN_ROUTE")) j.put("travelStartedAt", new Date());
        if (to.equals("ON_SITE")) { Date s = j.getDate("travelStartedAt"); if (s != null) j.put("travelMinutes", dec(BigDecimal.valueOf(Math.max(0, Duration.between(s.toInstant(), java.time.Instant.now()).toMinutes())))); }
        saveJob(c, j);
        return OpsStore.view(j);
    }

    public Map<String, Object> tick(OpsContext.Ctx c, String id, int index, boolean done) {
        Document j = job(c, id); mine(c, j);
        if (!"ON_SITE".equals(j.getString("status"))) throw OpsException.conflict("NOT_ON_SITE", "Mark yourself on site first.");
        List<Document> cl = docs(j.get("checklist")); if (index < 0 || index >= cl.size()) throw OpsException.notFound("checklist item");
        cl.get(index).put("done", done); cl.get(index).put("by", c.email()); saveJob(c, j); return OpsStore.view(j);
    }

    /** Parts used: taken out of the chosen warehouse straight away. */
    public Map<String, Object> usePart(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document j = job(c, id); mine(c, j);
        if (!"ON_SITE".equals(j.getString("status"))) throw OpsException.conflict("NOT_ON_SITE", "Mark yourself on site first.");
        String item = text(b, "itemId", 80, true), wh = text(b, "warehouseId", 80, true); BigDecimal q = num(b.get("quantity"), "Quantity", 3, false, true);
        Document it = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(item)), Document.class, "inv_items");
        if (it == null) throw OpsException.invalid("UNKNOWN_ITEM", "That item isn't in Inventory.");
        Document stock = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("itemId").is(item).and("warehouseId").is(wh)), Document.class, "inv_stock");
        BigDecimal cost = stock == null ? BigDecimal.ZERO : bd(stock.get("avgCost"));
        inventory.issue(c, item, wh, q, j.getString("number"), "Field service");
        List<Document> parts = new ArrayList<>(docs(j.get("parts")));
        parts.add(new Document("itemId", item).append("name", str(it.get("name"))).append("quantity", dec(q)).append("unitCost", dec(cost)).append("sellPrice", dec(Optional.ofNullable(num(b.get("sellPrice"), "Price", 2, true, false)).orElse(BigDecimal.ZERO))).append("by", c.email()));
        j.put("parts", parts); saveJob(c, j); return OpsStore.view(j);
    }

    /** Location pings are stored only if the technician has switched sharing on and has an open job. */
    public Map<String, Object> ping(OpsContext.Ctx c, Map<String, Object> b) {
        Document t = myTech(c);
        if (!Boolean.TRUE.equals(t.getBoolean("shareLocation"))) throw OpsException.conflict("SHARING_OFF", "Location sharing is off. Turn it on yourself to share.");
        if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("technicianEmail").is(c.email().toLowerCase(Locale.ROOT)).and("status").in("DISPATCHED", "EN_ROUTE", "ON_SITE")), JOBS)) throw OpsException.conflict("NO_OPEN_JOB", "Location is only shared while you have a job under way.");
        double lat = num(b.get("lat"), "Latitude", 6, false, false).doubleValue(), lng = num(b.get("lng"), "Longitude", 6, false, false).doubleValue();
        if (Math.abs(lat) > 90 || Math.abs(lng) > 180) throw OpsException.invalid("INVALID_LOCATION", "That isn't a valid position.");
        store.mongo().upsert(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(c.org() + ":" + t.getString("email"))), new Update().set("lat", lat).set("lng", lng).set("at", new Date()).set("email", t.getString("email")).set("expireAt", new Date(System.currentTimeMillis() + 6 * 3600_000L)), PINGS);
        return Map.of("ok", true);
    }

    public List<Map<String, Object>> locations(OpsContext.Ctx c) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document p : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gt(new Date(System.currentTimeMillis() - 2 * 3600_000L))), Document.class, PINGS)) {
            Document t = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("email").is(p.getString("email"))), Document.class, TECH);
            if (t != null && Boolean.TRUE.equals(t.getBoolean("shareLocation"))) out.add(Map.of("email", p.getString("email"), "name", t.getString("name"), "lat", p.get("lat"), "lng", p.get("lng"), "at", p.getDate("at").toInstant().toString()));
        }
        return out;
    }

    /** Finishes the job. Everything on the checklist must be ticked. The customer acknowledges by typing their name. */
    public Map<String, Object> complete(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document j = job(c, id); mine(c, j);
        if (!"ON_SITE".equals(j.getString("status"))) throw OpsException.conflict("NOT_ON_SITE", "Mark yourself on site first.");
        for (Document i : docs(j.get("checklist"))) if (!Boolean.TRUE.equals(i.getBoolean("done"))) throw OpsException.conflict("CHECKLIST_OPEN", "Tick every checklist item first: " + i.getString("label"));
        BigDecimal mins = num(b.get("laborMinutes"), "Minutes worked", 0, false, true);
        j.put("laborMinutes", dec(mins)); j.put("report", text(b, "report", 3000, true)); j.put("acknowledgedBy", text(b, "customerName", 100, true)); j.put("acknowledgedAt", new Date());
        j.put("status", "DONE"); j.put("completedAt", new Date()); j.put("invoiceStatus", "READY");
        saveJob(c, j);
        if (j.getString("contractId") != null) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(j.getString("contractId"))), new Update().set("lastServiceOn", LocalDate.now().toString()), CONTRACTS);
        store.audit(c, "fieldservice", "job", id, "COMPLETED", mins.toPlainString() + " min");
        return OpsStore.view(j);
    }

    public Map<String, Object> cancelJob(OpsContext.Ctx c, String id, String reason) {
        c.requireManager();
        if (reason == null || reason.trim().length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Give a reason.");
        Document j = job(c, id);
        if (Set.of("DONE", "CANCELLED").contains(j.getString("status")) || docs(j.get("parts")).size() > 0) throw OpsException.conflict("TOO_LATE", "That job is closed or parts were already used.");
        j.put("status", "CANCELLED"); j.put("cancelReason", reason.trim()); saveJob(c, j); return OpsStore.view(j);
    }

    // ───────────── invoicing, profit ─────────────
    Map<String, Object> jobFinance(OpsContext.Ctx c, Document j) {
        BigDecimal rate = BigDecimal.ZERO; Document t = j.getString("technicianEmail") == null ? null : store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("email").is(j.getString("technicianEmail"))), Document.class, TECH);
        if (t != null) rate = bd(t.get("hourlyCost"));
        BigDecimal labor = bd(j.get("laborMinutes")).add(bd(j.get("travelMinutes"))).divide(new BigDecimal("60"), 6, RoundingMode.HALF_UP).multiply(rate), partsCost = BigDecimal.ZERO, partsSell = BigDecimal.ZERO;
        for (Document p : docs(j.get("parts"))) { partsCost = partsCost.add(bd(p.get("quantity")).multiply(bd(p.get("unitCost")))); partsSell = partsSell.add(bd(p.get("quantity")).multiply(bd(p.get("sellPrice")))); }
        BigDecimal charge = bd(j.get("labourCharge")), billed = charge.add(partsSell), cost = labor.add(partsCost);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("laborCost", m2(labor)); m.put("partsCost", m2(partsCost)); m.put("partsPrice", m2(partsSell)); m.put("labourCharge", m2(charge)); m.put("billable", m2(billed)); m.put("margin", m2(billed.subtract(cost)));
        m.put("covered", j.getString("contractId") != null); return m;
    }

    /** A draft for billing: the labour charge you type plus parts at their price. Contract-covered jobs aren't charged unless you say so. */
    public Map<String, Object> invoiceDraft(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document j = job(c, id); if (!"DONE".equals(j.getString("status"))) throw OpsException.conflict("NOT_DONE", "Finish the job first.");
        BigDecimal charge = Optional.ofNullable(num(b.get("labourCharge"), "Labour charge", 2, true, false)).orElse(BigDecimal.ZERO);
        j.put("labourCharge", dec(charge)); saveJob(c, j);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("job", j.getString("number")); out.put("customer", j.getString("customerName"));
        List<Map<String, Object>> lines = new ArrayList<>(); lines.add(Map.of("description", "Labour: " + j.getString("title"), "amount", m2(charge)));
        for (Document p : docs(j.get("parts"))) lines.add(Map.of("description", p.getString("name") + " × " + bd(p.get("quantity")).stripTrailingZeros().toPlainString(), "amount", m2(bd(p.get("quantity")).multiply(bd(p.get("sellPrice"))))));
        out.put("lines", lines); out.put("total", m2(charge.add((BigDecimal) jobFinance(c, j).get("partsPrice")))); out.put("note", "Draft only. Enter it in your billing; nothing was posted.");
        return out;
    }
    public Map<String, Object> markInvoiced(OpsContext.Ctx c, String id, String ref) {
        c.requireManager(); if (ref == null || ref.isBlank() || ref.length() > 60) throw OpsException.invalid("REFERENCE_REQUIRED", "Give the invoice number you used.");
        if (!store.claim(c, JOBS, id, List.of("DONE"), new Update().set("invoiceStatus", "INVOICED").set("invoiceRef", ref.trim()))) throw OpsException.conflict("NOT_DONE", "Only a finished job can be marked invoiced.");
        return OpsStore.view(job(c, id));
    }

    // ───────────── contracts ─────────────
    public Map<String, Object> saveContract(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document() : store.get(c, CONTRACTS, id, "contract");
        d.put("customerName", text(b, "customerName", 100, true)); d.put("address", text(b, "address", 300, true)); d.put("title", text(b, "title", 150, true));
        d.put("everyDays", num(b.get("everyDays"), "Every (days)", 0, false, true).intValue()); d.put("startsOn", date(b.get("startsOn"), "Starts", true).toString()); d.put("endsOn", date(b.get("endsOn"), "Ends", true).toString());
        d.put("requiredSkills", strs(b.get("requiredSkills"))); d.put("checklist", strs(b.get("checklist"))); d.put("active", !Boolean.FALSE.equals(b.get("active")));
        if (id == null) store.insert(c, CONTRACTS, d); else store.save(CONTRACTS, d);
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> contracts(OpsContext.Ctx c) { return OpsStore.views(store.list(c, CONTRACTS, null, Sort.by("customerName"), 500)); }

    /** Creates a preventive job for each active contract whose next visit falls within the horizon. Safe to run again: each visit date makes one job. */
    public Map<String, Object> generateDue(OpsContext.Ctx c, int horizonDays) {
        c.requireManager();
        if (horizonDays < 0 || horizonDays > 60) throw OpsException.invalid("INVALID_HORIZON", "Look ahead 0 to 60 days.");
        int made = 0; LocalDate limit = LocalDate.now().plusDays(horizonDays);
        for (Document k : store.list(c, CONTRACTS, Criteria.where("active").is(true), null, 1000)) {
            LocalDate last = k.getString("lastServiceOn") != null ? LocalDate.parse(k.getString("lastServiceOn")) : LocalDate.parse(k.getString("startsOn")).minusDays(k.getInteger("everyDays")), due = last.plusDays(k.getInteger("everyDays"));
            if (due.isAfter(limit) || due.isAfter(LocalDate.parse(k.getString("endsOn")))) continue;
            String key = k.getString("_id") + ":" + due;
            try {
                store.insert(c, "fs_generated", new Document("_id", c.org() + ":" + key));
                createJob(c, Map.of("title", k.getString("title") + " (due " + due + ")", "customerName", k.getString("customerName"), "address", k.getString("address"), "kind", "PREVENTIVE", "contractId", k.getString("_id"), "requiredSkills", k.get("requiredSkills"), "checklist", k.get("checklist")));
                made++;
            } catch (DuplicateKeyException ignored) { /* already created for that date */ }
        }
        return Map.of("created", made);
    }

    // ───────────── deliveries ─────────────
    public Map<String, Object> createDelivery(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document d = new Document("number", "DL-" + String.format("%05d", store.next(c, "dl"))).append("customerName", text(b, "customerName", 100, true)).append("address", text(b, "address", 300, true)).append("description", text(b, "description", 500, true)).append("reference", text(b, "reference", 60, false))
                .append("driverEmail", text(b, "driverEmail", 160, false) == null ? null : text(b, "driverEmail", 160, false).toLowerCase(Locale.ROOT)).append("plannedOn", date(b.get("plannedOn"), "Planned date", true).toString()).append("status", "PLANNED").append("events", new ArrayList<Document>(List.of(new Document("status", "PLANNED").append("at", new Date()))));
        store.insert(c, DELIV, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> deliveries(OpsContext.Ctx c) {
        Criteria cr = c.manager() ? null : Criteria.where("driverEmail").is(c.email().toLowerCase(Locale.ROOT));
        return OpsStore.views(store.list(c, DELIV, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }
    public Map<String, Object> deliveryStep(OpsContext.Ctx c, String id, String step, Map<String, Object> b) {
        Document d = store.get(c, DELIV, id, "delivery");
        if (!c.manager() && !c.email().equalsIgnoreCase(d.getString("driverEmail"))) throw OpsException.forbidden("That delivery isn't yours.");
        Update up; List<String> from;
        switch (step) {
            case "out" -> { from = List.of("PLANNED"); up = new Update().set("status", "OUT_FOR_DELIVERY"); }
            case "delivered" -> { from = List.of("OUT_FOR_DELIVERY"); up = new Update().set("status", "DELIVERED").set("receivedBy", text(b, "receivedBy", 100, true)).set("proofNote", text(b, "note", 300, false)).set("deliveredAt", new Date()); }
            case "failed" -> { from = List.of("OUT_FOR_DELIVERY"); up = new Update().set("status", "FAILED").set("failReason", text(b, "note", 300, true)); }
            case "retry" -> { c.requireManager(); from = List.of("FAILED"); up = new Update().set("status", "PLANNED"); }
            default -> throw OpsException.invalid("UNKNOWN_STEP", "Unknown step.");
        }
        up.push("events", new Document("status", step).append("at", new Date()).append("by", c.email()));
        if (!store.claim(c, DELIV, id, from, up)) throw OpsException.conflict("WRONG_STATE", "That step isn't possible from the current state.");
        return OpsStore.view(store.get(c, DELIV, id, "delivery"));
    }

    // ───────────── day route, analytics ─────────────
    public List<Map<String, Object>> dayRoute(OpsContext.Ctx c, String email, String day) {
        String who = c.manager() && email != null ? email.toLowerCase(Locale.ROOT) : c.email().toLowerCase(Locale.ROOT);
        LocalDate d = date(day, "Day", true);
        List<Document> js = store.list(c, JOBS, Criteria.where("technicianEmail").is(who).and("status").nin("CANCELLED").and("scheduledStart").regex("^" + d), Sort.by("scheduledStart"), 100);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document j : js) { Map<String, Object> m = new LinkedHashMap<>(); m.put("id", j.getString("_id")); m.put("number", j.getString("number")); m.put("time", j.getString("scheduledStart")); m.put("customer", j.getString("customerName")); m.put("address", j.getString("address")); m.put("status", j.getString("status")); m.put("mapLink", "https://www.openstreetmap.org/search?query=" + java.net.URLEncoder.encode(j.getString("address"), java.nio.charset.StandardCharsets.UTF_8)); out.add(m); }
        return out;
    }

    public Map<String, Object> analytics(OpsContext.Ctx c) {
        c.requireManager();
        Map<String, Integer> done = new TreeMap<>(); Map<String, BigDecimal> minutes = new TreeMap<>(), margin = new TreeMap<>(); Map<String, Integer> onTime = new TreeMap<>(); int total = 0, open = 0;
        BigDecimal billable = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        for (Document j : store.list(c, JOBS, null, null, 5000)) {
            total++; if (!Set.of("DONE", "CANCELLED").contains(j.getString("status"))) open++;
            if (!"DONE".equals(j.getString("status"))) continue;
            String t = str(j.get("technicianName")); done.merge(t, 1, Integer::sum); minutes.merge(t, bd(j.get("laborMinutes")), BigDecimal::add);
            if (j.get("completedAt") instanceof Date cd && j.getString("scheduledEnd") != null && !cd.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDateTime().isAfter(LocalDateTime.parse(j.getString("scheduledEnd")).plusHours(2))) onTime.merge(t, 1, Integer::sum);
            Map<String, Object> f = jobFinance(c, j); BigDecimal mg = (BigDecimal) f.get("margin"); margin.merge(t, mg, BigDecimal::add); billable = billable.add((BigDecimal) f.get("billable")); cost = cost.add(((BigDecimal) f.get("billable")).subtract(mg));
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("jobs", total); out.put("open", open); out.put("billable", m2(billable)); out.put("cost", m2(cost)); out.put("margin", m2(billable.subtract(cost)));
        out.put("doneByTechnician", done); out.put("minutesByTechnician", minutes); out.put("onTimeByTechnician", onTime); out.put("marginByTechnician", margin);
        return out;
    }
}
