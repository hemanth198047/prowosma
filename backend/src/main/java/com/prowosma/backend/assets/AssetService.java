package com.prowosma.backend.assets;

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
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.YearMonth;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Asset register: hardware, software licences (seats), accessories and consumables (quantity).
 * A hardware asset is out with one person at a time (conditional status change), a licence never has more people than seats, and a consumable never goes below zero.
 * Disposal needs a second manager. Depreciation is straight-line; a manager can post a month of it to accounting (one journal per asset and month, idempotent).
 * QR labels, relationships between assets, the discovery inbox, the disposal journal and purchase-order links are in {@link AssetLinks}.
 */
@Service
public class AssetService {
    static final String ASSETS = "ast_assets", ASSIGN = "ast_assignments", MAINT = "ast_maintenance", AUDITS = "ast_audits", REQS = "ast_requests";
    private static final Pattern TAG = Pattern.compile("^[A-Z0-9][A-Z0-9-]{0,29}$");
    private static final Set<String> TYPES = Set.of("HARDWARE", "LICENSE", "ACCESSORY", "CONSUMABLE");
    private final OpsStore store;

    private final com.prowosma.backend.accounting.app.AccContext accCtx;
    private final com.prowosma.backend.accounting.app.AccJournals journals;

    public AssetService(OpsStore store, com.prowosma.backend.accounting.app.AccContext accCtx, com.prowosma.backend.accounting.app.AccJournals journals) { this.store = store; this.accCtx = accCtx; this.journals = journals; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }

    // ───────────── register ─────────────
    public Map<String, Object> save(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document() : store.get(c, ASSETS, id, "asset");
        if (id == null) {
            String type = oneOf(b, "type", TYPES, null);
            String tag = str(b.get("tag")).toUpperCase(Locale.ROOT);
            if (tag.isEmpty()) tag = "AST-" + String.format("%05d", store.next(c, "asset"));
            if (!TAG.matcher(tag).matches()) throw OpsException.invalid("INVALID_TAG", "A tag is up to 30 capital letters, digits or hyphens.");
            d.append("type", type).append("tag", tag).append("status", "IN_STOCK").append("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("createdAt", new Date()).append("createdBy", c.email());
        }
        String type = d.getString("type");
        d.put("name", text(b, "name", 150, true));
        for (String[] f : new String[][]{{"category", "80"}, {"model", "100"}, {"serial", "100"}, {"vendor", "100"}, {"location", "100"}, {"notes", "1000"}, {"poNumber", "40"}}) if (b.containsKey(f[0])) d.put(f[0], text(b, f[0], Integer.parseInt(f[1]), false));
        if (b.containsKey("purchaseDate")) { LocalDate p = date(b.get("purchaseDate"), "Purchase date", false); d.put("purchaseDate", p == null ? null : p.toString()); }
        if (b.containsKey("purchaseCost")) { BigDecimal v = num(b.get("purchaseCost"), "Purchase cost", 2, true, false); d.put("purchaseCost", v == null ? null : dec(v)); }
        if (b.containsKey("salvageValue")) { BigDecimal v = num(b.get("salvageValue"), "Salvage value", 2, true, false); d.put("salvageValue", v == null ? null : dec(v)); }
        if (b.containsKey("usefulLifeMonths")) { BigDecimal v = num(b.get("usefulLifeMonths"), "Useful life", 0, false, false); if (v != null && v.intValue() > 600) throw OpsException.invalid("INVALID_LIFE", "At most 600 months."); d.put("usefulLifeMonths", v == null ? null : v.intValue()); }
        if (b.containsKey("depreciationMethod") || b.containsKey("decliningRatePct")) {
            String m = b.get("depreciationMethod") == null || str(b.get("depreciationMethod")).isEmpty() ? "STRAIGHT_LINE" : str(b.get("depreciationMethod")).toUpperCase(Locale.ROOT);
            if (!Set.of("STRAIGHT_LINE", "DECLINING_BALANCE").contains(m)) throw OpsException.invalid("INVALID_METHOD", "Depreciation is STRAIGHT_LINE or DECLINING_BALANCE.");
            BigDecimal r = num(b.get("decliningRatePct"), "Yearly rate", 2, false, false);
            if ("DECLINING_BALANCE".equals(m) && (r == null || r.signum() <= 0 || r.compareTo(BigDecimal.valueOf(100)) > 0)) throw OpsException.invalid("INVALID_RATE", "Declining balance needs a yearly rate above 0 and up to 100 percent.");
            String oldM = d.getString("depreciationMethod") == null ? "STRAIGHT_LINE" : d.getString("depreciationMethod");
            BigDecimal oldR = d.get("decliningRatePct") == null ? null : bd(d.get("decliningRatePct"));
            boolean changed = !oldM.equals(m) || ("DECLINING_BALANCE".equals(m) && (oldR == null || oldR.compareTo(r) != 0));
            if (id != null && changed && store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("assetId").is(id)), DEP))
                throw OpsException.conflict("DEPRECIATION_STARTED", "Depreciation has already been posted for this asset, so its method and rate can't change.");
            d.put("depreciationMethod", m); d.put("decliningRatePct", "DECLINING_BALANCE".equals(m) ? dec(r) : null);
        }
        if (b.containsKey("openingAccumulated") || b.containsKey("openingThrough")) {
            BigDecimal oa = num(b.get("openingAccumulated"), "Opening depreciation", 2, true, false);
            String through = str(b.get("openingThrough"));
            if (oa != null && oa.signum() > 0) { try { YearMonth.parse(through); } catch (Exception e) { throw OpsException.invalid("INVALID_MONTH", "Say the month the opening depreciation runs to, like 2024-12."); } }
            d.put("openingAccumulated", oa == null ? null : dec(oa)); d.put("openingThrough", oa == null || oa.signum() == 0 ? null : through);
        }
        if (b.containsKey("warrantyEnds")) { LocalDate w = date(b.get("warrantyEnds"), "Warranty end", false); d.put("warrantyEnds", w == null ? null : w.toString()); }
        if (b.containsKey("insurer") || b.containsKey("insurancePolicy") || b.containsKey("insuranceEnds")) {
            LocalDate e = date(b.get("insuranceEnds"), "Insurance end", false);
            d.put("insurance", new Document("insurer", text(b, "insurer", 100, false)).append("policy", text(b, "insurancePolicy", 60, false)).append("ends", e == null ? null : e.toString()));
        }
        if (b.containsKey("maintenanceEveryDays")) { BigDecimal v = num(b.get("maintenanceEveryDays"), "Maintenance interval", 0, false, false); d.put("maintenanceEveryDays", v == null ? null : v.intValue()); }
        if (d.getString("poNumber") != null && !store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("number").is(d.getString("poNumber"))), "prc_orders")) throw OpsException.invalid("UNKNOWN_PO", "No purchase order with that number in Procurement.");
        if (type.equals("LICENSE")) {
            if (b.containsKey("totalSeats") || id == null) {
                int seats = num(b.get("totalSeats"), "Seats", 0, false, true).intValue();
                if (id != null && seats < docs(d.get("seatUsers")).size()) throw OpsException.invalid("SEATS_IN_USE", "More people than that already hold a seat.");
                d.put("totalSeats", seats);
            }
            if (b.containsKey("renewalDate")) { LocalDate r = date(b.get("renewalDate"), "Renewal date", false); d.put("renewalDate", r == null ? null : r.toString()); }
            if (id == null) d.put("seatUsers", new ArrayList<String>());
        }
        if (type.equals("CONSUMABLE")) {
            if (id == null) d.put("quantity", dec(num(b.get("quantity"), "Quantity", 0, true, true)));
            if (b.containsKey("reorderLevel")) { BigDecimal v = num(b.get("reorderLevel"), "Reorder level", 0, true, false); d.put("reorderLevel", v == null ? null : dec(v)); }
        }
        try { store.save(ASSETS, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("TAG_EXISTS", "An asset with that tag already exists."); }
        if (store.mongo().count(Query.query(org(c).and("tag").is(d.getString("tag")).and("_id").ne(d.getString("_id"))), ASSETS) > 0) { store.mongo().remove(Query.query(Criteria.where("_id").is(d.getString("_id"))), ASSETS); throw OpsException.conflict("TAG_EXISTS", "An asset with that tag already exists."); }
        store.audit(c, "assets", "asset", d.getString("_id"), id == null ? "CREATED" : "EDITED", null);
        return view(c, d);
    }

    public Map<String, Object> view(OpsContext.Ctx c, Document d) {
        Map<String, Object> v = OpsStore.view(d);
        if (d.get("purchaseCost") != null && d.get("usefulLifeMonths") != null && d.get("purchaseDate") != null) {
            BigDecimal cost = bd(d.get("purchaseCost")), salvage = bd(d.get("salvageValue"));
            int life = d.getInteger("usefulLifeMonths");
            long months = Math.max(0, Math.min(life, ChronoUnit.MONTHS.between(LocalDate.parse(d.getString("purchaseDate")), LocalDate.now())));
            BigDecimal base = cost.subtract(salvage).max(BigDecimal.ZERO);
            BigDecimal acc = cumulativeFor(d, cost, base, months, life);
            v.put("accumulatedDepreciation", acc); v.put("bookValue", cost.subtract(acc));
        }
        if ("LICENSE".equals(d.getString("type"))) { int used = docs0(d.get("seatUsers")).size(); v.put("seatsUsed", used); v.put("seatsFree", d.getInteger("totalSeats", 0) - used); }
        return v;
    }
    private static List<?> docs0(Object o) { return o == null ? List.of() : (List<?>) o; }

    public List<Map<String, Object>> list(OpsContext.Ctx c, String type, String status, String q) {
        List<Criteria> all = new ArrayList<>();
        if (type != null && !type.isBlank()) all.add(Criteria.where("type").is(type.toUpperCase(Locale.ROOT)));
        if (status != null && !status.isBlank()) all.add(Criteria.where("status").is(status.toUpperCase(Locale.ROOT)));
        if (q != null && !q.isBlank()) { String rx = ".*" + Pattern.quote(q.trim()) + ".*"; all.add(new Criteria().orOperator(Criteria.where("name").regex(rx, "i"), Criteria.where("tag").regex(rx, "i"), Criteria.where("serial").regex(rx, "i"))); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, ASSETS, all.isEmpty() ? null : new Criteria().andOperator(all), Sort.by("tag"), 1000)) out.add(view(c, d));
        return out;
    }

    public Map<String, Object> get(OpsContext.Ctx c, String id) {
        Document d = store.get(c, ASSETS, id, "asset");
        Map<String, Object> v = view(c, d);
        v.put("history", OpsStore.views(store.list(c, ASSIGN, Criteria.where("assetId").is(id), Sort.by(Sort.Direction.DESC, "at"), 200)));
        v.put("maintenance", OpsStore.views(store.list(c, MAINT, Criteria.where("assetId").is(id), Sort.by(Sort.Direction.DESC, "createdAt"), 100)));
        v.put("log", store.history(c, "asset", id));
        return v;
    }

    /** Printable label content. The tag is limited to characters a Code 39 barcode can carry; the same tag is also given as a QR code picture. */
    public Map<String, Object> label(OpsContext.Ctx c, String id) {
        Document d = store.get(c, ASSETS, id, "asset");
        return Map.of("tag", d.getString("tag"), "name", d.getString("name"), "barcodeText", d.getString("tag"), "format", "CODE39", "qrSvg", AssetLinks.qrSvg(d.getString("tag")));
    }

    // ───────────── checkout and return ─────────────
    public Map<String, Object> checkout(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        String to = text(b, "to", 254, true).toLowerCase(Locale.ROOT);
        if (!to.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw OpsException.invalid("INVALID_EMAIL", "Enter the person's email.");
        String type = d.getString("type");
        LocalDate due = date(b.get("dueBack"), "Due back", false);
        if (due != null && due.isBefore(LocalDate.now())) throw OpsException.invalid("PAST_DUE", "The due date is in the past.");
        Document rec = new Document("assetId", id).append("tag", d.getString("tag")).append("to", to).append("at", now()).append("by", c.email()).append("kind", "OUT").append("dueBack", due == null ? null : due.toString());
        switch (type) {
            case "HARDWARE", "ACCESSORY" -> {
                if (!store.claim(c, ASSETS, id, List.of("IN_STOCK"), new Update().set("status", "ASSIGNED").set("assignedTo", to))) throw OpsException.conflict("NOT_AVAILABLE", "That asset isn't in stock, so it can't be checked out.");
            }
            case "LICENSE" -> {
                long ok = store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("seatUsers").ne(to).and("$expr").is(new Document("$lt", List.of(new Document("$size", "$seatUsers"), "$totalSeats")))),
                        new Update().push("seatUsers", to).set("updatedAt", new Date()), ASSETS).getModifiedCount();
                if (ok != 1) throw OpsException.conflict("NO_SEAT", "No free seat, or that person already holds one.");
            }
            case "CONSUMABLE" -> {
                BigDecimal q = num(b.get("quantity"), "Quantity", 0, false, true);
                long ok = store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("quantity").gte(dec(q))), new Update().inc("quantity", dec(q.negate())).set("updatedAt", new Date()), ASSETS).getModifiedCount();
                if (ok != 1) throw OpsException.conflict("NOT_ENOUGH", "Not enough in stock.");
                rec.append("quantity", dec(q)); rec.put("kind", "ISSUE");
            }
            default -> throw OpsException.invalid("BAD_TYPE", "Unknown type.");
        }
        if ("ACCESSORY".equals(type) || "HARDWARE".equals(type) || "LICENSE".equals(type)) rec.append("open", true);
        store.insert(c, ASSIGN, rec);
        store.audit(c, "assets", "asset", id, "CHECKED_OUT", to);
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    public Map<String, Object> checkin(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        String type = d.getString("type");
        if (type.equals("CONSUMABLE")) throw OpsException.invalid("NOT_RETURNABLE", "Issued consumables aren't returned. Add stock instead.");
        String condition = oneOf(b, "condition", Set.of("GOOD", "DAMAGED", "NEEDS_REPAIR"), "GOOD");
        String who;
        if (type.equals("LICENSE")) {
            who = text(b, "from", 254, true).toLowerCase(Locale.ROOT);
            if (store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("seatUsers").is(who)), new Update().pull("seatUsers", who), ASSETS).getModifiedCount() != 1) throw OpsException.conflict("NO_SUCH_SEAT", "That person doesn't hold a seat.");
        } else {
            who = d.getString("assignedTo");
            String next = condition.equals("GOOD") ? "IN_STOCK" : "IN_REPAIR";
            if (!store.claim(c, ASSETS, id, List.of("ASSIGNED"), new Update().set("status", next).unset("assignedTo"))) throw OpsException.conflict("NOT_OUT", "That asset isn't checked out.");
        }
        store.mongo().updateMulti(Query.query(org(c).and("assetId").is(id).and("to").is(who).and("open").is(true)), new Update().set("open", false).set("returnedAt", now()).set("returnCondition", condition), ASSIGN);
        store.audit(c, "assets", "asset", id, "RETURNED", who + " " + condition);
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    public Map<String, Object> addStock(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        if (!"CONSUMABLE".equals(d.getString("type"))) throw OpsException.invalid("NOT_CONSUMABLE", "Only consumables have a quantity.");
        BigDecimal q = num(b.get("quantity"), "Quantity", 0, false, true);
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id)), new Update().inc("quantity", dec(q)).set("updatedAt", new Date()), ASSETS);
        store.audit(c, "assets", "asset", id, "STOCK_ADDED", q.toPlainString());
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    // ───────────── maintenance ─────────────
    public Map<String, Object> openMaintenance(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document a = store.get(c, ASSETS, id, "asset");
        String kind = oneOf(b, "kind", Set.of("SERVICE", "REPAIR"), "SERVICE");
        if (kind.equals("REPAIR")) {
            if (!store.claim(c, ASSETS, id, List.of("IN_STOCK", "IN_REPAIR"), new Update().set("status", "IN_REPAIR"))) throw OpsException.conflict("ASSIGNED", "Check the asset in before sending it for repair.");
        }
        Document m = new Document("assetId", id).append("tag", a.getString("tag")).append("kind", kind).append("status", "OPEN").append("vendor", text(b, "vendor", 100, false)).append("note", text(b, "note", 500, false));
        LocalDate sched = date(b.get("scheduledFor"), "Scheduled date", false); if (sched != null) m.append("scheduledFor", sched.toString());
        store.insert(c, MAINT, m);
        store.audit(c, "assets", "asset", id, "MAINTENANCE_OPENED", kind);
        return OpsStore.view(m);
    }

    public Map<String, Object> closeMaintenance(OpsContext.Ctx c, String mid, Map<String, Object> b) {
        c.requireManager();
        Document m = store.get(c, MAINT, mid, "maintenance record");
        BigDecimal cost = num(b.get("cost"), "Cost", 2, true, false);
        Update u = new Update().set("status", "DONE").set("doneAt", now()).set("closedBy", c.email());
        if (cost != null) u.set("cost", dec(cost));
        if (!store.claim(c, MAINT, mid, List.of("OPEN"), u)) throw OpsException.conflict("ALREADY_DONE", "That job is already closed.");
        if ("REPAIR".equals(m.getString("kind"))) store.claim(c, ASSETS, m.getString("assetId"), List.of("IN_REPAIR"), new Update().set("status", "IN_STOCK"));
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(m.getString("assetId"))), new Update().set("lastMaintainedOn", LocalDate.now().toString()), ASSETS);
        store.audit(c, "assets", "asset", m.getString("assetId"), "MAINTENANCE_DONE", cost == null ? null : cost.toPlainString());
        return OpsStore.view(store.get(c, MAINT, mid, "maintenance record"));
    }

    public List<Map<String, Object>> maintenanceDue(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document a : store.list(c, ASSETS, Criteria.where("maintenanceEveryDays").ne(null).and("status").nin("DISPOSED", "RETIRED", "LOST"), null, 2000)) {
            String last = a.getString("lastMaintainedOn") != null ? a.getString("lastMaintainedOn") : a.getString("purchaseDate");
            if (last == null) continue;
            LocalDate due = LocalDate.parse(last).plusDays(a.getInteger("maintenanceEveryDays"));
            if (!due.isAfter(LocalDate.now().plusDays(30))) out.add(Map.of("id", a.getString("_id"), "tag", a.getString("tag"), "name", a.getString("name"), "dueOn", due.toString(), "overdue", due.isBefore(LocalDate.now())));
        }
        out.sort(Comparator.comparing(m -> (String) m.get("dueOn")));
        return out;
    }

    // ───────────── lifecycle and disposal ─────────────
    public Map<String, Object> setStatus(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        String to = oneOf(b, "status", Set.of("IN_STOCK", "RETIRED", "LOST"), null);
        String reason = text(b, "reason", 300, true);
        List<String> from = to.equals("IN_STOCK") ? List.of("RETIRED") : List.of("IN_STOCK", "IN_REPAIR", "ASSIGNED");
        Update u = new Update().set("status", to).set("statusReason", reason);
        if (!to.equals("IN_STOCK")) u.unset("assignedTo");
        if (!store.claim(c, ASSETS, id, from, u)) throw OpsException.conflict("BAD_TRANSITION", "That change isn't allowed from the asset's current status.");
        store.audit(c, "assets", "asset", id, to, reason);
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    public Map<String, Object> requestDisposal(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Update u = new Update().set("disposal", new Document("method", oneOf(b, "method", Set.of("SOLD", "SCRAPPED", "DONATED", "RECYCLED"), null)).append("reason", text(b, "reason", 300, true))
                .append("proceeds", dec(Optional.ofNullable(num(b.get("proceeds"), "Proceeds", 2, true, false)).orElse(BigDecimal.ZERO))).append("buyer", text(b, "buyer", 150, false)).append("reference", text(b, "reference", 80, false)).append("requestedBy", c.email()).append("at", now()));
        if (!store.claim(c, ASSETS, id, List.of("IN_STOCK", "RETIRED", "IN_REPAIR"), u.set("status", "DISPOSAL_PENDING"))) throw OpsException.conflict("NOT_DISPOSABLE", "Check the asset in first. Only assets in stock, retired or in repair can be disposed of.");
        store.audit(c, "assets", "asset", id, "DISPOSAL_REQUESTED", null);
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    public Map<String, Object> decideDisposal(OpsContext.Ctx c, String id, boolean approve) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        Document disp = d.get("disposal", Document.class);
        if (disp != null && c.email().equals(disp.getString("requestedBy"))) throw OpsException.forbidden("A different manager must decide on the disposal.");
        Update u = approve ? new Update().set("status", "DISPOSED").set("disposal.approvedBy", c.email()).set("disposedAt", now()).set("disposal.bookValueEstimate", view(c, d).get("bookValue") instanceof BigDecimal bv ? dec(bv) : null) : new Update().set("status", "RETIRED").unset("disposal");
        if (!store.claim(c, ASSETS, id, List.of("DISPOSAL_PENDING"), u)) throw OpsException.conflict("NOT_PENDING", "No disposal is waiting for this asset.");
        store.audit(c, "assets", "asset", id, approve ? "DISPOSED" : "DISPOSAL_REFUSED", null);
        return view(c, store.get(c, ASSETS, id, "asset"));
    }

    // ───────────── depreciation posting ─────────────
    static final String DEP = "ast_depreciation", SETTINGS = "ast_settings";

    public Map<String, Object> depreciationAccounts(OpsContext.Ctx c) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("expenseAccountId", d == null ? null : d.getString("expenseAccountId")); m.put("accumulatedAccountId", d == null ? null : d.getString("accumulatedAccountId"));
        m.put("costAccountId", d == null ? null : d.getString("costAccountId")); m.put("proceedsAccountId", d == null ? null : d.getString("proceedsAccountId")); m.put("gainLossAccountId", d == null ? null : d.getString("gainLossAccountId"));
        return m;
    }

    public Map<String, Object> saveDepreciationAccounts(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String e = str(b.get("expenseAccountId")), a = str(b.get("accumulatedAccountId"));
        if (e.length() > 80 || a.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid.");
        if (!e.isEmpty() && e.equals(a)) throw OpsException.invalid("SAME_ACCOUNT", "The expense and accumulated depreciation accounts must be different.");
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, SETTINGS);
        if (d == null) d = new Document("_id", c.org()).append("organizationId", c.org());
        d.put("expenseAccountId", e.isEmpty() ? null : e); d.put("accumulatedAccountId", a.isEmpty() ? null : a); d.put("updatedBy", c.email());
        // accounts for the journal that records a disposal (optional until a disposal is posted)
        for (String k : new String[]{"costAccountId", "proceedsAccountId", "gainLossAccountId"}) {
            if (!b.containsKey(k)) continue;
            String v = str(b.get(k));
            if (v.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid.");
            d.put(k, v.isEmpty() ? null : v);
        }
        store.save(SETTINGS, d);
        store.audit(c, "assets", "depreciation", c.org(), "ACCOUNTS_SAVED", null);
        return depreciationAccounts(c);
    }

    // ───────────── accounts per asset class (category) ─────────────
    static final String CLASS_ACCOUNTS = "ast_class_accounts";
    static final String[] ACCOUNT_KEYS = {"costAccountId", "accumulatedAccountId", "expenseAccountId", "gainLossAccountId"};

    private static String classKey(String org, String category) { return org + ":" + category.trim().toLowerCase(java.util.Locale.ROOT); }

    /** The accounts chosen for each asset class. A class only needs the accounts that differ from the company's own (set under the depreciation accounts). */
    public List<Map<String, Object>> classAccounts(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("category")).limit(500), Document.class, CLASS_ACCOUNTS)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("category", d.getString("category"));
            for (String k : ACCOUNT_KEYS) m.put(k, d.getString(k));
            m.put("updatedBy", d.getString("updatedBy"));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> saveClassAccounts(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String category = str(b.get("category"));
        if (category.isEmpty() || category.length() > 80) throw OpsException.invalid("INVALID_CATEGORY", "Give the asset class (the category on the asset), up to 80 characters.");
        Document d = new Document("_id", classKey(c.org(), category)).append("organizationId", c.org()).append("category", category);
        for (String k : ACCOUNT_KEYS) {
            String v = str(b.get(k));
            if (v.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid.");
            if (!v.isEmpty() && !store.mongo().exists(Query.query(Criteria.where("_id").is(v).and("organizationId").is(c.org())), "acc_accounts"))
                throw OpsException.invalid("UNKNOWN_ACCOUNT", "One of those accounts isn't in this workspace's chart of accounts.");
            d.put(k, v.isEmpty() ? null : v);
        }
        if (d.getString("expenseAccountId") != null && d.getString("expenseAccountId").equals(d.getString("accumulatedAccountId")))
            throw OpsException.invalid("SAME_ACCOUNT", "The expense and accumulated depreciation accounts must be different.");
        if (ACCOUNT_KEYS.length == java.util.Arrays.stream(ACCOUNT_KEYS).filter(k -> d.getString(k) == null).count()) throw OpsException.invalid("NOTHING_CHOSEN", "Choose at least one account for this class.");
        d.put("updatedBy", c.email());
        store.mongo().save(d, CLASS_ACCOUNTS);
        store.audit(c, "assets", "class-accounts", category, "SAVED", null);
        return classAccounts(c).stream().filter(m -> category.equalsIgnoreCase(String.valueOf(m.get("category")))).findFirst().orElse(Map.of());
    }

    public void deleteClassAccounts(OpsContext.Ctx c, String category) {
        c.requireManager();
        store.mongo().remove(Query.query(Criteria.where("_id").is(classKey(c.org(), category)).and("organizationId").is(c.org())), CLASS_ACCOUNTS);
        store.audit(c, "assets", "class-accounts", category, "REMOVED", null);
    }

    /** The accounts that apply to one asset: its class's own where chosen, the company's for the rest. Already-posted journals are never re-pointed. */
    Map<String, Object> accountsFor(OpsContext.Ctx c, Map<String, Object> company, Document asset) {
        Map<String, Object> m = new LinkedHashMap<>(company);
        String cat = asset.getString("category");
        if (cat == null || cat.isBlank()) return m;
        Document k = store.mongo().findOne(Query.query(Criteria.where("_id").is(classKey(c.org(), cat))), Document.class, CLASS_ACCOUNTS);
        if (k != null) for (String key : ACCOUNT_KEYS) if (k.getString(key) != null) m.put(key, k.getString(key));
        return m;
    }

    /** What was posted for a month: one line per asset. */
    public List<Map<String, Object>> depreciationFor(OpsContext.Ctx c, String month) {
        YearMonth.parse(month);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, DEP, Criteria.where("month").is(month), Sort.by("tag"), 5000)) out.add(OpsStore.view(d));
        return out;
    }

    /**
     * Posts one month's straight-line depreciation: for each asset with a cost, a life and a purchase date, the charge is the change in accumulated
     * depreciation between the month before and this one (the same formula the register shows), so the months add up to cost less salvage exactly.
     * The first charge is the month after the purchase month. One journal per asset and month, keyed so that running the month again posts nothing twice.
     * A disposed asset stops at its disposal month. Only a month that has ended can be posted.
     */
    public Map<String, Object> postDepreciation(OpsContext.Ctx c, String monthText) {
        c.requireManager();
        YearMonth month;
        try { month = YearMonth.parse(str(monthText)); } catch (Exception e) { throw OpsException.invalid("INVALID_MONTH", "Use a month like 2026-03."); }
        if (!month.atEndOfMonth().isBefore(LocalDate.now())) throw OpsException.conflict("MONTH_NOT_OVER", "Depreciation can only be posted for a month that has ended.");
        Map<String, Object> acc = depreciationAccounts(c);
        String expense = (String) acc.get("expenseAccountId"), accumulated = (String) acc.get("accumulatedAccountId");
        boolean hasClasses = store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org())), CLASS_ACCOUNTS);
        if ((expense == null || accumulated == null) && !hasClasses) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the depreciation expense and accumulated depreciation accounts first.");
        int posted = 0, already = 0, skipped = 0; BigDecimal total = BigDecimal.ZERO;
        try {
            com.prowosma.backend.accounting.app.AccContext.Ctx ac = accCtx.of(c.email());
            for (Document a : store.list(c, ASSETS, Criteria.where("purchaseCost").ne(null).and("usefulLifeMonths").ne(null).and("purchaseDate").ne(null), Sort.by("tag"), 5000)) {
                int life = a.getInteger("usefulLifeMonths", 0);
                BigDecimal base = bd(a.get("purchaseCost")).subtract(bd(a.get("salvageValue"))).max(BigDecimal.ZERO);
                Date disposed = a.getString("status") != null && "DISPOSED".equals(a.getString("status")) ? (Date) a.get("disposedAt") : null;
                Document dispDoc = a.get("disposal", Document.class);
                if (dispDoc != null && dispDoc.getString("entryId") != null) { skipped++; continue; }          // already off the books
                if (a.getString("openingThrough") != null && !month.isAfter(YearMonth.parse(a.getString("openingThrough")))) { skipped++; continue; }   // covered by the opening figure
                if (life <= 0 || base.signum() == 0 || (disposed != null && YearMonth.from(disposed.toInstant().atZone(java.time.ZoneId.of("UTC")).toLocalDate()).isBefore(month))) { skipped++; continue; }
                long k = ChronoUnit.MONTHS.between(YearMonth.from(LocalDate.parse(a.getString("purchaseDate"))), month);
                if (k < 1 || k > life) { skipped++; continue; }
                BigDecimal amount = cumulativeFor(a, bd(a.get("purchaseCost")), base, k, life).subtract(cumulativeFor(a, bd(a.get("purchaseCost")), base, k - 1, life));
                if (amount.signum() <= 0) { skipped++; continue; }
                String recordId = c.org() + ":" + a.getString("_id") + ":" + month;
                if (store.mongo().exists(Query.query(Criteria.where("_id").is(recordId)), DEP)) { already++; continue; }
                // never more than cost less salvage in total: the opening figure and every month already posted count against it
                BigDecimal charged = bd(a.get("openingAccumulated"));
                for (Document prior : store.list(c, DEP, Criteria.where("assetId").is(a.getString("_id")), null, 2000)) charged = charged.add(bd(prior.get("amount")));
                BigDecimal room = base.subtract(charged).max(BigDecimal.ZERO);
                if (amount.compareTo(room) > 0) amount = room;
                if (amount.signum() <= 0) { skipped++; continue; }
                Map<String, Object> mine = accountsFor(c, acc, a);
                String exp = (String) mine.get("expenseAccountId"), accu = (String) mine.get("accumulatedAccountId");
                if (exp == null || accu == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the depreciation expense and accumulated depreciation accounts for " + (a.getString("category") == null ? "assets without a class" : "the \"" + a.getString("category") + "\" class") + " first." + (posted > 0 ? " (" + posted + " asset(s) were already posted; run the month again to continue.)" : ""));
                String label = "Depreciation " + a.getString("tag") + " " + month;
                var e = journals.postSystem(ac, "DEPRECIATION", month.atEndOfMonth().toString(), label, a.getString("tag"), "asset-dep:" + recordId,
                        List.of(new com.prowosma.backend.accounting.core.JournalRules.LineIn(exp, amount, BigDecimal.ZERO, label), new com.prowosma.backend.accounting.core.JournalRules.LineIn(accu, BigDecimal.ZERO, amount, label)));
                store.save(DEP, new Document("_id", recordId).append("organizationId", c.org()).append("assetId", a.getString("_id")).append("tag", a.getString("tag")).append("month", month.toString())
                        .append("amount", dec(amount)).append("entryId", e.getId()).append("entryLabel", e.getLabel()).append("postedBy", c.email()).append("postedAt", now()));
                posted++; total = total.add(amount);
            }
        } catch (com.prowosma.backend.accounting.core.AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage() + (posted > 0 ? " (" + posted + " asset(s) were already posted; run the month again to continue.)" : ""));
        }
        store.audit(c, "assets", "depreciation", month.toString(), "POSTED", posted + " posted");
        return Map.of("month", month.toString(), "posted", posted, "alreadyPosted", already, "skipped", skipped, "total", total);
    }

    /**
     * Depreciation to date after k months. Straight line: base x k / life. Declining balance: each month takes the yearly rate / 12 of what is still on the books, but never less than what straight line over
     * the months left would take (so it switches to straight line when that is larger and always ends at the salvage value, with no lump at the end). Each month is rounded to 2 decimals as it is charged,
     * and the total is the sum of those charges, so the months add up exactly.
     */
    static BigDecimal cumulativeFor(Document a, BigDecimal cost, BigDecimal base, long months, int life) {
        if (!"DECLINING_BALANCE".equals(a.getString("depreciationMethod")) || a.get("decliningRatePct") == null) return cumulative(base, months, life);
        BigDecimal m = bd(a.get("decliningRatePct")).divide(BigDecimal.valueOf(1200), 12, RoundingMode.HALF_UP);
        BigDecimal salvage = cost.subtract(base), nbv = cost, cum = BigDecimal.ZERO;
        for (int i = 1; i <= Math.min(months, life); i++) {
            BigDecimal room = nbv.subtract(salvage).max(BigDecimal.ZERO);
            BigDecimal db = nbv.multiply(m).setScale(2, RoundingMode.HALF_UP);
            BigDecimal sl = room.divide(BigDecimal.valueOf(life - i + 1), 2, RoundingMode.HALF_UP);
            BigDecimal charge = i == life ? room : db.max(sl).min(room);
            cum = cum.add(charge); nbv = nbv.subtract(charge);
        }
        return cum.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal cumulative(BigDecimal base, long months, int life) {
        return base.multiply(BigDecimal.valueOf(months)).divide(BigDecimal.valueOf(life), 2, RoundingMode.HALF_UP);
    }

    // ───────────── audits ─────────────
    public Map<String, Object> startAudit(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String loc = text(b, "location", 100, false);
        Criteria cr = Criteria.where("type").in("HARDWARE", "ACCESSORY").and("status").in("IN_STOCK", "ASSIGNED", "IN_REPAIR");
        if (loc != null) cr = cr.and("location").is(loc);
        List<String> expected = new ArrayList<>(); for (Document a : store.list(c, ASSETS, cr, null, 5000)) expected.add(a.getString("tag"));
        Document d = new Document("name", text(b, "name", 100, true)).append("location", loc).append("status", "OPEN").append("expected", expected).append("found", new ArrayList<Document>()).append("unexpected", new ArrayList<String>());
        store.insert(c, AUDITS, d);
        return OpsStore.view(d);
    }

    public Map<String, Object> scan(OpsContext.Ctx c, String id, String tag) {
        c.requireManager();
        String t = str(tag).toUpperCase(Locale.ROOT);
        if (!TAG.matcher(t).matches()) throw OpsException.invalid("INVALID_TAG", "That isn't a valid tag.");
        Document a = store.get(c, AUDITS, id, "audit");
        if (!"OPEN".equals(a.getString("status"))) throw OpsException.conflict("CLOSED", "This audit is closed.");
        boolean expected = ((List<?>) a.get("expected")).contains(t);
        Update u = expected ? new Update().addToSet("found", t) : new Update().addToSet("unexpected", t);
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("status").is("OPEN")), u, AUDITS);
        return auditView(store.get(c, AUDITS, id, "audit"));
    }

    private Map<String, Object> auditView(Document a) {
        Map<String, Object> v = OpsStore.view(a);
        List<?> exp = (List<?>) a.get("expected"), found = (List<?>) a.get("found");
        List<Object> missing = new ArrayList<>(exp); missing.removeAll(found);
        v.put("expectedCount", exp.size()); v.put("foundCount", found.size()); v.put("missing", missing); v.remove("expected");
        return v;
    }

    public Map<String, Object> closeAudit(OpsContext.Ctx c, String id) {
        c.requireManager();
        if (!store.claim(c, AUDITS, id, List.of("OPEN"), new Update().set("status", "CLOSED").set("closedBy", c.email()).set("closedAt", now()))) throw OpsException.conflict("CLOSED", "This audit is already closed.");
        store.audit(c, "assets", "audit", id, "CLOSED", null);
        return auditView(store.get(c, AUDITS, id, "audit"));
    }

    public List<Map<String, Object>> audits(OpsContext.Ctx c) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>(); for (Document a : store.list(c, AUDITS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 100)) out.add(auditView(a)); return out;
    }

    // ───────────── service requests ─────────────
    public Map<String, Object> request(OpsContext.Ctx c, Map<String, Object> b) {
        String tag = text(b, "assetTag", 30, false);
        if (tag != null && !store.mongo().exists(Query.query(org(c).and("tag").is(tag.toUpperCase(Locale.ROOT))), ASSETS)) throw OpsException.invalid("UNKNOWN_TAG", "No asset has that tag.");
        Document d = new Document("number", "SR-" + String.format("%05d", store.next(c, "assetreq"))).append("requester", c.email()).append("kind", oneOf(b, "kind", Set.of("NEW_DEVICE", "REPAIR", "ACCESS", "LICENSE", "OTHER"), "OTHER"))
                .append("summary", text(b, "summary", 150, true)).append("detail", text(b, "detail", 2000, false)).append("assetTag", tag == null ? null : tag.toUpperCase(Locale.ROOT)).append("status", "OPEN").append("comments", new ArrayList<Document>());
        store.insert(c, REQS, d);
        return OpsStore.view(d);
    }

    public List<Map<String, Object>> requests(OpsContext.Ctx c, String scope) {
        Criteria cr = (!"all".equals(scope) || !c.manager()) ? Criteria.where("requester").is(c.email()) : null;
        return OpsStore.views(store.list(c, REQS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }

    public Map<String, Object> updateRequest(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = store.get(c, REQS, id, "request");
        boolean mine = c.email().equals(d.getString("requester"));
        if (!c.manager() && !mine) throw OpsException.notFound("request");
        Update u = new Update();
        String comment = text(b, "comment", 1000, false);
        if (comment != null) u.push("comments", new Document("by", c.email()).append("at", now()).append("text", comment));
        if (b.containsKey("status")) {
            c.requireManager();
            u.set("status", oneOf(b, "status", Set.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED"), null));
            if (b.containsKey("assignee")) u.set("assignee", text(b, "assignee", 254, false));
        }
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id)), u.set("updatedAt", new Date()), REQS);
        return OpsStore.view(store.get(c, REQS, id, "request"));
    }

    // ───────────── reports ─────────────
    public Map<String, Object> report(OpsContext.Ctx c) {
        c.requireManager();
        Map<String, Integer> byStatus = new TreeMap<>(), byType = new TreeMap<>(); BigDecimal cost = BigDecimal.ZERO, book = BigDecimal.ZERO;
        List<Map<String, Object>> warranty = new ArrayList<>(), renewals = new ArrayList<>(), licenses = new ArrayList<>(), overdue = new ArrayList<>(), low = new ArrayList<>();
        LocalDate today = LocalDate.now();
        for (Document d : store.list(c, ASSETS, null, null, 5000)) {
            byStatus.merge(d.getString("status"), 1, Integer::sum); byType.merge(d.getString("type"), 1, Integer::sum);
            Map<String, Object> v = view(c, d);
            if (!Set.of("DISPOSED", "LOST").contains(d.getString("status"))) { cost = cost.add(bd(d.get("purchaseCost"))); book = book.add(v.get("bookValue") != null ? (BigDecimal) v.get("bookValue") : bd(d.get("purchaseCost"))); }
            String w = d.getString("warrantyEnds");
            if (w != null && !Set.of("DISPOSED", "LOST").contains(d.getString("status")) && LocalDate.parse(w).isBefore(today.plusDays(61))) warranty.add(Map.of("tag", d.getString("tag"), "name", d.getString("name"), "ends", w, "expired", LocalDate.parse(w).isBefore(today)));
            if ("LICENSE".equals(d.getString("type"))) {
                licenses.add(Map.of("tag", d.getString("tag"), "name", d.getString("name"), "seats", d.getInteger("totalSeats", 0), "used", docs0(d.get("seatUsers")).size()));
                String r = d.getString("renewalDate"); if (r != null && LocalDate.parse(r).isBefore(today.plusDays(91))) renewals.add(Map.of("tag", d.getString("tag"), "name", d.getString("name"), "renewsOn", r));
            }
            if ("CONSUMABLE".equals(d.getString("type")) && d.get("reorderLevel") != null && bd(d.get("quantity")).compareTo(bd(d.get("reorderLevel"))) <= 0) low.add(Map.of("tag", d.getString("tag"), "name", d.getString("name"), "quantity", bd(d.get("quantity"))));
        }
        for (Document r : store.list(c, ASSIGN, Criteria.where("open").is(true).and("dueBack").lt(today.toString()), null, 500)) overdue.add(Map.of("tag", r.getString("tag"), "to", r.getString("to"), "dueBack", r.getString("dueBack")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byStatus", byStatus); out.put("byType", byType); out.put("purchaseCost", cost); out.put("bookValue", book);
        out.put("warrantyEndingOrEnded", warranty); out.put("licenseRenewalsDue", renewals); out.put("licenseUtilization", licenses); out.put("overdueReturns", overdue); out.put("lowConsumables", low);
        out.put("maintenanceDue", maintenanceDue(c));
        return out;
    }

    public String registerCsv(OpsContext.Ctx c) {
        StringBuilder sb = new StringBuilder();
        try { registerCsv(c, sb); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return sb.toString();
    }

    /** Every asset, written as it is read (1,000 at a time), so a large register is neither cut short nor held in memory whole. */
    public void registerCsv(OpsContext.Ctx c, Appendable out) throws java.io.IOException {
        c.requireManager();
        out.append("tag,name,type,status,assigned_to,serial,location,purchase_date,purchase_cost,warranty_ends\n");
        java.io.IOException[] failed = new java.io.IOException[1];
        store.each(c, ASSETS, null, Sort.by("tag"), d -> {
            if (failed[0] != null) return;
            StringBuilder sb = new StringBuilder();
            sb.append(csv(d.getString("tag"))).append(',').append(csv(d.getString("name"))).append(',').append(d.getString("type")).append(',').append(d.getString("status")).append(',').append(csv(d.getString("assignedTo"))).append(',').append(csv(d.getString("serial")))
              .append(',').append(csv(d.getString("location"))).append(',').append(str(d.get("purchaseDate"))).append(',').append(d.get("purchaseCost") == null ? "" : bd(d.get("purchaseCost")).toPlainString()).append(',').append(str(d.get("warrantyEnds"))).append('\n');
            try { out.append(sb); } catch (java.io.IOException ex) { failed[0] = ex; }
        });
        if (failed[0] != null) throw failed[0];
    }
}
