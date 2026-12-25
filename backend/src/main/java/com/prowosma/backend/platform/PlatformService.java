package com.prowosma.backend.platform;

import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.ops.OpsException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Platform owner console, kept apart from each customer's own administration.
 * Who the platform owners are comes only from the server setting app.platform.owners (a comma separated list of sign-in emails). Empty means nobody.
 * This service reads workspace names, owners, member counts, plan and status. It never reads a customer's business records.
 * Still not built: certificates and proxy for custom domains, usage-based and per-module pricing, churn analytics, white-label beyond what exists elsewhere.
 */
@Service
public class PlatformService {
    private final MongoTemplate mongo;
    private final ObjectProvider<MeterRegistry> meters;
    private final Set<String> owners = new HashSet<>();
    private final AtomicLong lastBench = new AtomicLong();

    public PlatformService(MongoTemplate mongo, ObjectProvider<MeterRegistry> meters, @Value("${app.platform.owners:}") String ownerList) {
        this.mongo = mongo; this.meters = meters;
        for (String s : ownerList.split(",")) if (!s.isBlank()) owners.add(s.trim().toLowerCase(Locale.ROOT));
    }
    public static final Set<String> MODULES = Set.of("inventory", "procurement", "expense", "assets", "forms", "board", "commerce", "manufacturing", "fieldservice", "planning", "devqa", "subscriptions", "lowcode", "secgov", "command", "flows", "hub", "prefs");

    /** Owners named in the server setting (cannot be removed here) plus owners added by an existing owner through the console. */
    public boolean isOwner(String email) {
        if (email == null) return false;
        String e = email.trim().toLowerCase(Locale.ROOT);
        return owners.contains(e) || mongo.exists(Query.query(Criteria.where("_id").is(e)), "platform_owners");
    }
    private boolean anyOwner() { return !owners.isEmpty() || mongo.count(new Query(), "platform_owners") > 0; }

    public List<Map<String, Object>> owners(String email) {
        need(email);
        Map<String, Map<String, Object>> out = new TreeMap<>();
        for (String o : owners) out.put(o, new LinkedHashMap<>(Map.of("email", o, "source", "SERVER_SETTING", "removable", false)));
        for (Document d : mongo.findAll(Document.class, "platform_owners")) {
            String o = d.getString("_id");
            if (out.containsKey(o)) continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("email", o); m.put("source", "ADDED"); m.put("addedBy", d.getString("addedBy")); m.put("removable", true); out.put(o, m);
        }
        return new ArrayList<>(out.values());
    }
    /** Owners can add owners. Anyone added has full platform access, so it is audited and only an existing owner can do it. */
    public Map<String, Object> addOwner(String email, String newEmail) {
        String by = need(email);
        String n = s(newEmail).toLowerCase(Locale.ROOT);
        if (!n.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || n.length() > 254) throw OpsException.invalid("INVALID_EMAIL", "Enter the sign-in email address of the new owner.");
        if (isOwner(n)) throw OpsException.invalid("ALREADY_OWNER", "That person is already a platform owner.");
        mongo.insert(new Document("_id", n).append("addedBy", by).append("addedAt", new Date()), "platform_owners");
        audit(by, "ADD_OWNER", n, "");
        return Map.of("email", n, "source", "ADDED");
    }
    public void removeOwner(String email, String target) {
        String by = need(email);
        String t = s(target).toLowerCase(Locale.ROOT);
        if (owners.contains(t)) throw OpsException.invalid("SERVER_OWNER", "That owner comes from the server setting and can only be removed there.");
        if (!mongo.exists(Query.query(Criteria.where("_id").is(t)), "platform_owners")) throw OpsException.notFound("owner");
        if (t.equals(by) && owners.isEmpty() && mongo.count(new Query(), "platform_owners") <= 1) throw OpsException.invalid("LAST_OWNER", "You are the only platform owner. Add another owner first.");
        mongo.remove(Query.query(Criteria.where("_id").is(t)), "platform_owners");
        audit(by, "REMOVE_OWNER", t, "");
    }
    public String requireOwner(String email) { return need(email); }
    public void record(String by, String action, String target, String note) { audit(by, action, target, note); }
    private String need(String email) { if (!isOwner(email)) throw OpsException.forbidden("Platform administration is limited to the platform owners."); return email.trim().toLowerCase(Locale.ROOT); }
    private static String s(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Map<String, Object> view(Document d) { Map<String, Object> m = new LinkedHashMap<>(); for (var e : d.entrySet()) { Object v = e.getValue(); m.put(e.getKey().equals("_id") ? "id" : e.getKey(), v instanceof Decimal128 x ? x.bigDecimalValue() : v); } return m; }
    private static BigDecimal money(Object v, String label) { try { BigDecimal b = new BigDecimal(s(v)); if (b.signum() < 0) throw new NumberFormatException(); return b.setScale(2, RoundingMode.HALF_UP); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_AMOUNT", label + " must be zero or more."); } }
    private static int whole(Object v, String label) { try { int i = Integer.parseInt(s(v)); if (i < 0) throw new NumberFormatException(); return i; } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_NUMBER", label + " must be a whole number, zero or more."); } }
    private void audit(String by, String action, String target, String note) { mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("by", by).append("action", action).append("target", target).append("note", note).append("at", new Date()), "platform_audit"); }

    public Map<String, Object> me(String email) { return Map.of("owner", isOwner(email), "configured", anyOwner()); }

    // ───────────── tenants ─────────────
    public List<Map<String, Object>> tenants(String email, String q) {
        need(email); List<Map<String, Object>> out = new ArrayList<>(); Map<String, Document> meta = new HashMap<>(); for (Document d : mongo.findAll(Document.class, "platform_tenants")) meta.put(d.getString("_id"), d);
        for (Workspace w : mongo.findAll(Workspace.class)) {
            if (!q.isBlank() && !(String.valueOf(w.getName()).toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)) || String.valueOf(w.getOwnerEmail()).toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)))) continue;
            Document t = meta.get(w.getId()); long members = mongo.count(Query.query(Criteria.where("organizationId").is(w.getId())), TeamMember.class);
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", w.getId()); m.put("name", w.getName()); m.put("ownerEmail", w.getOwnerEmail()); m.put("members", members); m.put("dataRegion", w.getDataRegion());
            m.put("status", t == null ? "ACTIVE" : t.getString("status")); m.put("planKey", t == null ? null : t.getString("planKey")); m.put("trialEndsOn", t == null ? null : t.getString("trialEndsOn")); m.put("seatQuota", t == null ? null : t.get("seatQuota")); m.put("overSeatQuota", t != null && t.get("seatQuota") instanceof Integer sq && sq > 0 && members > sq); out.add(m);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("name")))); return out;
    }
    public Map<String, Object> setStatus(String email, String id, String status, String reason) {
        String by = need(email); if (!Set.of("ACTIVE", "SUSPENDED").contains(status)) throw OpsException.invalid("INVALID_STATUS", "Active or suspended."); if (!mongo.exists(Query.query(Criteria.where("_id").is(id)), Workspace.class)) throw OpsException.notFound("workspace");
        if (status.equals("SUSPENDED") && reason.length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Give a reason for suspending (5+ characters).");
        mongo.upsert(Query.query(Criteria.where("_id").is(id)), new Update().set("status", status).set("statusReason", reason.isEmpty() ? null : reason).set("statusBy", by).set("statusAt", new Date()).setOnInsert("createdAt", new Date()), "platform_tenants");
        com.prowosma.backend.config.TenantGate.forgetStatic(id); audit(by, status.equals("SUSPENDED") ? "SUSPEND" : "REACTIVATE", id, reason); return Map.of("id", id, "status", status, "note", "Users of that workspace are blocked within about 15 seconds. The owner can still sign in to other workspaces.");
    }
    /** Records a deletion request. A different owner must approve, and nothing is deleted by this product yet. */
    public Map<String, Object> requestDeletion(String email, String id, String reason) {
        String by = need(email); if (reason.length() < 10) throw OpsException.invalid("REASON_REQUIRED", "Give a reason (10+ characters)."); if (!mongo.exists(Query.query(Criteria.where("_id").is(id)), Workspace.class)) throw OpsException.notFound("workspace");
        Document d = new Document("_id", UUID.randomUUID().toString()).append("workspaceId", id).append("reason", reason).append("requestedBy", by).append("status", "REQUESTED").append("at", new Date()); mongo.insert(d, "platform_deletions"); audit(by, "DELETION_REQUESTED", id, reason); return view(d);
    }
    public Map<String, Object> decideDeletion(String email, String reqId, boolean approve) {
        String by = need(email); Document d = mongo.findOne(Query.query(Criteria.where("_id").is(reqId)), Document.class, "platform_deletions"); if (d == null) throw OpsException.notFound("request");
        if (by.equals(d.getString("requestedBy"))) throw OpsException.conflict("OWN_REQUEST", "A different platform owner must decide.");
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(reqId).and("status").is("REQUESTED")), new Update().set("status", approve ? "APPROVED_NOT_EXECUTED" : "REJECTED").set("decidedBy", by).set("decidedAt", new Date()), "platform_deletions").getModifiedCount() != 1) throw OpsException.conflict("NOT_PENDING", "Already decided.");
        audit(by, approve ? "DELETION_APPROVED" : "DELETION_REJECTED", d.getString("workspaceId"), null); return Map.of("status", approve ? "APPROVED_NOT_EXECUTED" : "REJECTED", "note", "No data was deleted. Run the deletion separately, after previewing it.");
    }
    @org.springframework.beans.factory.annotation.Autowired(required = false) private TenantData tenantData;
    @Value("${app.platform.deletion-enabled:false}") private boolean deletionEnabled;
    @Value("${app.platform.deletion-grace-days:7}") private int graceDays;

    private Document approvedDeletion(String reqId) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(reqId)), Document.class, "platform_deletions"); if (d == null) throw OpsException.notFound("request");
        if (!Set.of("APPROVED_NOT_EXECUTED", "FAILED_RETRYABLE").contains(String.valueOf(d.getString("status")))) throw OpsException.conflict("NOT_APPROVED", "Only an approved request that has not been carried out can be previewed or executed.");
        return d;
    }
    /** What a deletion would remove, and whether each safeguard is met. Changes nothing. */
    public Map<String, Object> deletionPreview(String email, String reqId) {
        need(email); Document d = approvedDeletion(reqId); String ws = d.getString("workspaceId");
        Date decided = d.getDate("decidedAt"); Date eligible = new Date(decided.getTime() + graceDays * 86_400_000L);
        Document t = mongo.findOne(Query.query(Criteria.where("_id").is(ws)), Document.class, "platform_tenants");
        Map<String, Object> m = new LinkedHashMap<>(); m.put("workspaceId", ws); m.put("records", tenantData.counts(ws));
        m.put("deletionEnabled", deletionEnabled); m.put("graceDays", graceDays); m.put("eligibleFrom", eligible); m.put("graceOver", !new Date().before(eligible)); m.put("suspended", t != null && "SUSPENDED".equals(t.getString("status"))); m.put("blockers", tenantData.blockers(ws));
        m.put("note", "Nothing was deleted. Files outside the file library (task attachments, meeting recordings) are not removed by this."); return m;
    }
    /** Irreversible. Needs: the feature switched on in configuration, an approved request, the grace period over, the workspace suspended, and the workspace id typed back. */
    public Map<String, Object> executeDeletion(String email, String reqId, String confirm) {
        String by = need(email);
        if (!deletionEnabled) throw OpsException.conflict("DELETION_DISABLED", "Deleting a workspace is switched off in this deployment's configuration (app.platform.deletion-enabled).");
        Document d = approvedDeletion(reqId); String ws = d.getString("workspaceId");
        if (by.equals(d.getString("requestedBy"))) throw OpsException.conflict("OWN_REQUEST", "A platform owner other than the requester must carry it out.");
        Date eligible = new Date(d.getDate("decidedAt").getTime() + graceDays * 86_400_000L);
        if (new Date().before(eligible)) throw OpsException.conflict("GRACE_PERIOD", "Not before " + eligible.toInstant() + " (" + graceDays + " days after approval).").with("eligibleFrom", eligible);
        Document t = mongo.findOne(Query.query(Criteria.where("_id").is(ws)), Document.class, "platform_tenants");
        if (t == null || !"SUSPENDED".equals(t.getString("status"))) throw OpsException.conflict("NOT_SUSPENDED", "Suspend the workspace first so nobody is writing to it while it is removed.");
        if (!ws.equals(confirm)) throw OpsException.invalid("CONFIRM_MISMATCH", "Type the workspace id exactly to confirm.");
        List<String> blockers = tenantData.blockers(ws);
        if (!blockers.isEmpty()) throw OpsException.conflict(blockers.get(0), blockers.contains("LEGAL_HOLD") ? "Files in this workspace are under legal hold. Release the hold first." : "A paid subscription is still active. Cancel it first.").with("blockers", blockers);
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(reqId).and("status").in("APPROVED_NOT_EXECUTED", "FAILED_RETRYABLE")), new Update().set("status", "EXECUTING").set("executedBy", by), "platform_deletions").getModifiedCount() != 1) throw OpsException.conflict("NOT_APPROVED", "Already being carried out.");
        audit(by, "DELETION_STARTED", ws, null);
        Map<String, Object> r;
        try { r = tenantData.erase(ws); }
        catch (RuntimeException e) { mongo.updateFirst(Query.query(Criteria.where("_id").is(reqId)), new Update().set("status", "FAILED_RETRYABLE").set("failure", String.valueOf(e.getMessage())), "platform_deletions"); audit(by, "DELETION_FAILED", ws, String.valueOf(e.getMessage())); throw OpsException.conflict("DELETION_FAILED", "Removal stopped part-way. Nothing is lost by running it again: it picks up where it stopped."); }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(reqId)), new Update().set("status", "EXECUTED").set("executedAt", new Date()).set("result", new Document(r)), "platform_deletions");
        mongo.upsert(Query.query(Criteria.where("_id").is(ws)), new Update().set("status", "DELETED").set("statusAt", new Date()), "platform_tenants");
        com.prowosma.backend.config.TenantGate.forgetStatic(ws); audit(by, "DELETION_EXECUTED", ws, String.valueOf(r.get("removed")));
        return r;
    }
    public List<Map<String, Object>> deletions(String email) { need(email); List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.find(new Query().with(Sort.by(Sort.Direction.DESC, "at")).limit(100), Document.class, "platform_deletions")) o.add(view(d)); return o; }

    // ───────────── plans, entitlements, coupons ─────────────
    public Map<String, Object> savePlan(String email, Map<String, Object> b) {
        String by = need(email); String key = s(b.get("key")).toLowerCase(Locale.ROOT); if (!key.matches("[a-z0-9_-]{2,30}")) throw OpsException.invalid("INVALID_KEY", "Key: 2 to 30 letters, digits, - or _.");
        List<String> mods = new ArrayList<>(); if (b.get("modules") instanceof List<?> l) for (Object o : l) { if (!MODULES.contains(s(o))) throw OpsException.invalid("UNKNOWN_MODULE", "Unknown module " + s(o) + "."); mods.add(s(o)); }
        Document d = new Document("_id", key).append("name", s(b.get("name")).isEmpty() ? key : s(b.get("name"))).append("monthlyPrice", new Decimal128(money(b.get("monthlyPrice"), "Monthly price"))).append("annualPrice", new Decimal128(money(b.get("annualPrice"), "Annual price"))).append("perUserMonthly", new Decimal128(money(b.getOrDefault("perUserMonthly", "0"), "Per-user price")))
                .append("currency", s(b.get("currency")).isEmpty() ? "INR" : s(b.get("currency")).toUpperCase(Locale.ROOT)).append("modules", b.get("modules") == null ? null : mods).append("seatQuota", whole(b.getOrDefault("seatQuota", 0), "Seats")).append("storageMb", whole(b.getOrDefault("storageMb", 0), "Storage")).append("aiCallsMonthly", whole(b.getOrDefault("aiCallsMonthly", 0), "AI calls")).append("active", !Boolean.FALSE.equals(b.get("active"))).append("updatedAt", new Date());
        mongo.save(d, "platform_plans"); audit(by, "PLAN_SAVED", key, null); return view(d);
    }
    public List<Map<String, Object>> plans(String email) { need(email); List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.findAll(Document.class, "platform_plans")) o.add(view(d)); return o; }
    /** Assigning a plan copies its module list onto the tenant. Ops modules are then limited to that list. Seat, storage and AI-call quotas then stop new additions. */
    public Map<String, Object> assignPlan(String email, String workspaceId, String planKey, Integer trialDays, String coupon) {
        String by = need(email); Document p = mongo.findOne(Query.query(Criteria.where("_id").is(planKey).and("active").is(true)), Document.class, "platform_plans"); if (p == null) throw OpsException.notFound("plan"); if (!mongo.exists(Query.query(Criteria.where("_id").is(workspaceId)), Workspace.class)) throw OpsException.notFound("workspace");
        String code = coupon == null ? "" : coupon.trim().toUpperCase(Locale.ROOT); if (!code.isEmpty()) { Document c = mongo.findOne(Query.query(Criteria.where("_id").is(code).and("active").is(true)), Document.class, "platform_coupons"); if (c == null || (c.getString("validUntil") != null && c.getString("validUntil").compareTo(LocalDate.now().toString()) < 0)) throw OpsException.invalid("COUPON_INVALID", "That coupon isn't valid."); }
        if (trialDays != null && (trialDays < 0 || trialDays > 90)) throw OpsException.invalid("INVALID_TRIAL", "Trial: 0 to 90 days.");
        Update u = new Update().set("planKey", planKey).set("entitledModules", p.get("modules")).set("seatQuota", p.getInteger("seatQuota")).set("storageMb", p.getInteger("storageMb")).set("aiCallsMonthly", p.getInteger("aiCallsMonthly")).set("couponCode", code.isEmpty() ? null : code).set("trialEndsOn", trialDays == null || trialDays == 0 ? null : LocalDate.now().plusDays(trialDays).toString()).set("planAt", new Date()).setOnInsert("status", "ACTIVE").setOnInsert("createdAt", new Date());
        Document prev = mongo.findOne(Query.query(Criteria.where("_id").is(workspaceId)), Document.class, "platform_tenants"); mongo.upsert(Query.query(Criteria.where("_id").is(workspaceId)), u, "platform_tenants");
        mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("workspaceId", workspaceId).append("kind", prev == null || prev.getString("planKey") == null ? "NEW_PLAN" : "PLAN_CHANGE").append("from", prev == null ? null : prev.getString("planKey")).append("to", planKey).append("at", new Date()), "platform_events");
        com.prowosma.backend.config.TenantGate.forgetStatic(workspaceId); audit(by, "PLAN_ASSIGNED", workspaceId, planKey); return Map.of("workspaceId", workspaceId, "planKey", planKey, "limitedToModules", p.get("modules") == null ? "all" : p.get("modules"), "note", "Module limits apply to the newer modules. Seat, storage and AI-call quotas then stop new additions.");
    }
    public Map<String, Object> saveCoupon(String email, Map<String, Object> b) {
        String by = need(email); String code = s(b.get("code")).toUpperCase(Locale.ROOT); if (!code.matches("[A-Z0-9_-]{3,20}")) throw OpsException.invalid("INVALID_CODE", "Code: 3 to 20 letters or digits.");
        int pct = whole(b.get("percentOff"), "Percent off"); if (pct < 1 || pct > 100) throw OpsException.invalid("INVALID_PERCENT", "1 to 100.");
        Document d = new Document("_id", code).append("percentOff", pct).append("validUntil", s(b.get("validUntil")).isEmpty() ? null : LocalDate.parse(s(b.get("validUntil"))).toString()).append("active", !Boolean.FALSE.equals(b.get("active"))); mongo.save(d, "platform_coupons"); audit(by, "COUPON_SAVED", code, null); return view(d);
    }
    public List<Map<String, Object>> rollouts(String email) {
        need(email); List<Map<String, Object>> o = new ArrayList<>(); for (String m : new TreeSet<>(MODULES)) { Document d = mongo.findOne(Query.query(Criteria.where("_id").is(m)), Document.class, "platform_rollouts"); Map<String, Object> r = new LinkedHashMap<>(); r.put("module", m); r.put("percent", d == null ? 100 : d.get("percent")); o.add(r); } return o;
    }
    /** Release a module to a share of workspaces. 100 means everyone (the record is removed); 0 means no one. */
    public Map<String, Object> setRollout(String email, String module, Object percent) {
        String by = need(email); if (!MODULES.contains(module)) throw OpsException.invalid("UNKNOWN_MODULE", "Unknown module " + module + ".");
        int p; try { p = Integer.parseInt(s(percent)); } catch (NumberFormatException e) { p = -1; } if (p < 0 || p > 100) throw OpsException.invalid("INVALID_PERCENT", "Percent must be a whole number from 0 to 100.");
        if (p == 100) mongo.remove(Query.query(Criteria.where("_id").is(module)), "platform_rollouts");
        else mongo.upsert(Query.query(Criteria.where("_id").is(module)), new Update().set("percent", p).set("by", by).set("at", new Date()), "platform_rollouts");
        com.prowosma.backend.config.TenantGate.forgetRollouts(); audit(by, "ROLLOUT_SET", module, p + "%");
        return Map.of("module", module, "percent", p, "note", "Applies within about 15 seconds. A workspace keeps the same answer as the percentage rises.");
    }
    public List<Map<String, Object>> coupons(String email) { need(email); List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.findAll(Document.class, "platform_coupons")) o.add(view(d)); return o; }

    /** Revenue shown here is computed from plan assignments and member counts. Nothing is charged by this product, so it is not collected revenue. */
    public Map<String, Object> metrics(String email) {
        need(email); Map<String, Document> plans = new HashMap<>(); for (Document p : mongo.findAll(Document.class, "platform_plans")) plans.put(p.getString("_id"), p); Map<String, Document> coupons = new HashMap<>(); for (Document c : mongo.findAll(Document.class, "platform_coupons")) coupons.put(c.getString("_id"), c);
        BigDecimal mrr = BigDecimal.ZERO; Map<String, Integer> byStatus = new TreeMap<>(), byPlan = new TreeMap<>(); int trials = 0, trialsEnding = 0; String today = LocalDate.now().toString(), week = LocalDate.now().plusDays(7).toString(); List<Map<String, Object>> health = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Document t : mongo.findAll(Document.class, "platform_tenants")) {
            seen.add(t.getString("_id")); String st = t.getString("status"); byStatus.merge(st == null ? "ACTIVE" : st, 1, Integer::sum); String pk = t.getString("planKey"); if (pk != null) byPlan.merge(pk, 1, Integer::sum);
            String tr = t.getString("trialEndsOn"); boolean inTrial = tr != null && tr.compareTo(today) >= 0; if (inTrial) { trials++; if (tr.compareTo(week) <= 0) trialsEnding++; }
            long members = mongo.count(Query.query(Criteria.where("organizationId").is(t.getString("_id"))), TeamMember.class);
            if (pk != null && "ACTIVE".equals(st) && !inTrial && plans.containsKey(pk)) { Document p = plans.get(pk); BigDecimal m = ((Decimal128) p.get("monthlyPrice")).bigDecimalValue().max(((Decimal128) p.get("annualPrice")).bigDecimalValue().divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP)).add(((Decimal128) p.get("perUserMonthly")).bigDecimalValue().multiply(BigDecimal.valueOf(members)));
                Document cp = t.getString("couponCode") == null ? null : coupons.get(t.getString("couponCode")); if (cp != null) m = m.multiply(BigDecimal.valueOf(100 - cp.getInteger("percentOff"))).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP); mrr = mrr.add(m); }
            List<String> flags = new ArrayList<>(); if ("SUSPENDED".equals(st)) flags.add("Suspended"); if (members <= 1) flags.add("Only one member"); if (t.get("seatQuota") instanceof Integer sq && sq > 0 && members > sq) flags.add("Over seat quota"); if (inTrial && tr.compareTo(week) <= 0) flags.add("Trial ends within 7 days"); if (!flags.isEmpty()) health.add(Map.of("workspaceId", t.getString("_id"), "flags", flags));
        }
        int untouched = 0; for (Workspace w : mongo.findAll(Workspace.class)) if (!seen.contains(w.getId())) untouched++;
        long changes = mongo.count(Query.query(Criteria.where("kind").is("PLAN_CHANGE")), "platform_events");
        return Map.of("tenantsByStatus", byStatus, "workspacesNeverManaged", untouched, "byPlan", byPlan, "trialsRunning", trials, "trialsEndingWithin7Days", trialsEnding, "estimatedMonthlyRecurring", mrr, "planChangesRecorded", changes, "attention", health,
                "note", "Estimated from plan assignments, member counts and coupons. Nothing is charged by this product, so this is not collected revenue. Churn and acquisition history only cover changes recorded since this console was first used.");
    }

    // ───────────── notices ─────────────
    public Map<String, Object> saveNotice(String email, Map<String, Object> b) {
        String by = need(email); if (s(b.get("title")).isEmpty() || s(b.get("message")).isEmpty()) throw OpsException.invalid("TEXT_REQUIRED", "A title and message are needed.");
        Document d = new Document("_id", UUID.randomUUID().toString()).append("kind", Set.of("MAINTENANCE", "INCIDENT", "INFO").contains(s(b.get("kind"))) ? s(b.get("kind")) : "INFO").append("title", s(b.get("title"))).append("message", s(b.get("message"))).append("startsAt", s(b.get("startsAt"))).append("endsAt", s(b.get("endsAt"))).append("active", true).append("by", by).append("at", new Date()); mongo.insert(d, "platform_notices"); audit(by, "NOTICE", d.getString("_id"), d.getString("title")); return view(d);
    }
    public Map<String, Object> endNotice(String email, String id) { String by = need(email); mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("active", false), "platform_notices"); audit(by, "NOTICE_ENDED", id, null); return Map.of("ended", true); }
    /** Shown to every signed-in user as a banner or status list. */
    public List<Map<String, Object>> activeNotices() { List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.find(Query.query(Criteria.where("active").is(true)).with(Sort.by(Sort.Direction.DESC, "at")).limit(10), Document.class, "platform_notices")) o.add(view(d)); return o; }
    public List<Map<String, Object>> audit(String email) { need(email); List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.find(new Query().with(Sort.by(Sort.Direction.DESC, "at")).limit(300), Document.class, "platform_audit")) o.add(view(d)); return o; }

    // ───────────── health and measured performance ─────────────
    public Map<String, Object> health(String email) {
        need(email); Runtime r = Runtime.getRuntime(); Map<String, Object> m = new LinkedHashMap<>(); m.put("uptimeMinutes", ManagementFactory.getRuntimeMXBean().getUptime() / 60000); m.put("heapUsedMb", (r.totalMemory() - r.freeMemory()) / 1048576); m.put("heapMaxMb", r.maxMemory() / 1048576); m.put("processors", r.availableProcessors()); m.put("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        long t0 = System.nanoTime(); try { mongo.getDb().runCommand(new Document("ping", 1)); m.put("databaseReachable", true); m.put("databasePingMs", (System.nanoTime() - t0) / 1_000_000.0); } catch (RuntimeException e) { m.put("databaseReachable", false); } return m;
    }
    /** Fixed targets, so a measurement can be judged. They are goals, not promises. */
    public static final Map<String, Object> TARGETS = Map.of("apiMeanMs", 300, "databasePingMs", 20, "indexedReadP95Ms", 25, "note", "Targets set for this product. Whether they hold under load has not been measured.");
    public Map<String, Object> performance(String email) {
        need(email); Map<String, Object> out = new LinkedHashMap<>(); out.put("targets", TARGETS); MeterRegistry reg = meters.getIfAvailable();
        if (reg != null) { long count = 0; double total = 0, max = 0; for (Timer t : reg.find("http.server.requests").timers()) { count += t.count(); total += t.totalTime(TimeUnit.MILLISECONDS); max = Math.max(max, t.max(TimeUnit.MILLISECONDS)); } out.put("requestsSinceStart", count); out.put("meanMs", count == 0 ? null : Math.round(total / count * 10) / 10.0); out.put("slowestMs", Math.round(max * 10) / 10.0); out.put("note", "Since this instance started. Mean and slowest only; there is no percentile data."); } else out.put("requestsSinceStart", "metrics not available");
        return out;
    }
    public Map<String, Object> benchmark(String email) {
        need(email); long now = System.currentTimeMillis(); long last = lastBench.get(); if (now - last < 60_000 || !lastBench.compareAndSet(last, now)) throw OpsException.conflict("TOO_SOON", "Run it at most once a minute.");
        double[] ms = new double[40]; for (int i = 0; i < ms.length; i++) { long t = System.nanoTime(); mongo.getCollection("workspaces").find(new Document("_id", "bench-" + i)).first(); ms[i] = (System.nanoTime() - t) / 1_000_000.0; } Arrays.sort(ms);
        return Map.of("samples", ms.length, "minMs", ms[0], "medianMs", ms[ms.length / 2], "p95Ms", ms[(int) Math.floor(ms.length * 0.95) - 1], "maxMs", ms[ms.length - 1], "what", "Primary-key lookups on the workspaces collection from this server, one run.", "note", "One run on one instance with whatever data is present. It says nothing about thousands of users or millions of records; no load test has been done.");
    }
    public List<Map<String, String>> limits() {
        return List.of(
                Map.of("item", "Charging customers", "note", "Done through Stripe checkout, billing portal and signed webhooks (repeat events are ignored). Never run against live Stripe keys from here. Plans on this console are records: a customer's real plan comes from Stripe."),
                Map.of("item", "Quotas", "note", "Seat, storage and AI-call limits on a plan stop NEW additions only; nobody is removed. 0 means no limit from the plan."),
                Map.of("item", "Data export and deletion", "note", "The workspace owner can export their own data. Deletion needs two owners, a grace period, a suspended workspace and the id typed back, is off unless configured, and has never been run on real data."),
                Map.of("item", "Custom domains", "note", "Ownership is checked by a DNS record. Certificates and the proxy that would serve a domain are not built, so a verified domain is not live."),
                Map.of("item", "Regional data", "note", "A region can be declared only where the deployment has storage configured for it; see Workspace settings for what is enforced."),
                Map.of("item", "Scalability", "note", "No load test has been run, so no capacity claim is made."),
                Map.of("item", "Suspension", "note", "Blocks signed-in users within about 15 seconds, and also public forms, booking, shop, CRM links, shared files and inbound events. The workspace owner can still reach billing and support."));
    }
}
