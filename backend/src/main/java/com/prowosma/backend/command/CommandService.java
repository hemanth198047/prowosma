package com.prowosma.backend.command;

import com.prowosma.backend.model.WorkspaceConfig;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Setup guide and command centre. The guide asks plain questions, recommends which modules to switch on from fixed rules (not AI), and lets an admin
 * review and change the list before anything is applied. Applying only changes feature switches, can be undone, and never removes data.
 * The command centre gathers what needs attention from the newer modules' own records. Explanations are fixed definitions, not generated.
 */
@Service
public class CommandService {
    private final OpsStore store;
    private final MongoTemplate mongo;
    private final WorkspaceConfigRepository configs;
    public CommandService(OpsStore store, WorkspaceConfigRepository configs) { this.store = store; this.mongo = store.mongo(); this.configs = configs; }

    /** key = feature flag key, then label, one-line description, page. */
    private static final Map<String, String[]> CATALOG = new LinkedHashMap<>();
    static {
        CATALOG.put("inventory", new String[]{"Inventory", "Stock, warehouses and movements", "/inventory"});
        CATALOG.put("procurement", new String[]{"Procurement", "Purchase orders and suppliers", "/procurement"});
        CATALOG.put("expense", new String[]{"Expenses", "Expense claims, trips and advances", "/expenses"});
        CATALOG.put("assets", new String[]{"Assets", "Asset register, assignment and maintenance", "/assets"});
        CATALOG.put("forms", new String[]{"Forms", "Forms and survey responses", "/forms"});
        CATALOG.put("board", new String[]{"Board and governance", "Board packs, resolutions and registers", "/board"});
        CATALOG.put("commerce", new String[]{"Commerce and POS", "Online shop, point of sale, loyalty", "/commerce"});
        CATALOG.put("manufacturing", new String[]{"Manufacturing", "Bills of material, planning and work orders", "/manufacturing"});
        CATALOG.put("fieldservice", new String[]{"Field service", "Technicians, jobs, dispatch and contracts", "/fieldservice"});
        CATALOG.put("planning", new String[]{"Planning", "Plans, forecasts, scenarios and objectives", "/planning"});
        CATALOG.put("devqa", new String[]{"Development and QA", "Issues, sprints, releases, tests and incidents", "/devqa"});
        CATALOG.put("subscriptions", new String[]{"Subscriptions", "Recurring plans, billing and renewals", "/subscriptions"});
        CATALOG.put("lowcode", new String[]{"App builder", "Build simple internal apps", "/lowcode"});
        CATALOG.put("secgov", new String[]{"Security and governance", "Access, policies, privacy and incidents", "/secgov"});
    }
    private static final Set<String> INDUSTRIES = Set.of("AGENCY", "RETAIL", "SOFTWARE", "MANUFACTURING", "FIELD_SERVICES", "SERVICES", "OTHER");
    private static final Map<String, List<String>> TEMPLATE = Map.of(
            "AGENCY", List.of("planning", "expense", "forms", "secgov"),
            "RETAIL", List.of("inventory", "procurement", "commerce", "expense", "assets"),
            "SOFTWARE", List.of("devqa", "subscriptions", "planning", "secgov", "lowcode"),
            "MANUFACTURING", List.of("inventory", "procurement", "manufacturing", "assets", "expense"),
            "FIELD_SERVICES", List.of("fieldservice", "inventory", "assets", "expense", "subscriptions"),
            "SERVICES", List.of("planning", "expense", "forms", "secgov"),
            "OTHER", List.of());

    // ───────────── setup guide ─────────────
    private static boolean yes(Map<String, Object> b, String k) { return Boolean.TRUE.equals(b.get(k)); }
    public Map<String, Object> recommend(OpsContext.Ctx c, Map<String, Object> b) {
        String industry = oneOf(b, "industry", INDUSTRIES, null); int team = b.get("teamSize") == null || str(b.get("teamSize")).isEmpty() ? 1 : num(b.get("teamSize"), "Team size", 0, false, true).intValue();
        Map<String, List<String>> why = new LinkedHashMap<>(); for (String m : TEMPLATE.get(industry)) why.computeIfAbsent(m, k -> new ArrayList<>()).add("Usual for " + industry.toLowerCase(Locale.ROOT).replace('_', ' ') + " businesses");
        Map<String, String> rules = new LinkedHashMap<>(); rules.put("sellsProducts", "inventory|You sell physical products"); rules.put("sellsOnline", "commerce|You sell online or at a counter"); rules.put("buysFromSuppliers", "procurement|You buy from suppliers"); rules.put("makesProducts", "manufacturing|You make products from parts");
        rules.put("sendsTechnicians", "fieldservice|You send people to customers' sites"); rules.put("recurringBilling", "subscriptions|You bill customers on a schedule"); rules.put("buildsSoftware", "devqa|You build software"); rules.put("tracksAssets", "assets|You own equipment you need to track");
        rules.put("staffExpenses", "expense|Staff spend money for the business"); rules.put("hasBoard", "board|You have a board or shareholders"); rules.put("handlesPersonalData", "secgov|You handle other people's personal data"); rules.put("needsCustomTools", "lowcode|You need small custom tools"); rules.put("plansAhead", "planning|You plan budgets or forecasts"); rules.put("collectsForms", "forms|You collect information with forms");
        for (var e : rules.entrySet()) if (yes(b, e.getKey())) { String[] p = e.getValue().split("\\|"); why.computeIfAbsent(p[0], k -> new ArrayList<>()).add(p[1]); }
        if (team >= 25) why.computeIfAbsent("secgov", k -> new ArrayList<>()).add("With 25 or more people, access reviews and policies matter more");
        List<Map<String, Object>> mods = new ArrayList<>(); for (var e : CATALOG.entrySet()) { boolean rec = why.containsKey(e.getKey()); mods.add(new LinkedHashMap<>(Map.of("key", e.getKey(), "label", e.getValue()[0], "description", e.getValue()[1], "link", e.getValue()[2], "recommended", rec, "reasons", why.getOrDefault(e.getKey(), List.of()), "currentlyOn", isOn(c, e.getKey())))); }
        List<Map<String, Object>> checklist = new ArrayList<>(); for (String m : why.keySet()) checklist.add(Map.of("text", "Set up " + CATALOG.get(m)[0], "link", CATALOG.get(m)[2]));
        checklist.add(Map.of("text", "Invite your team and give managers the roles they need", "link", "/team")); checklist.add(Map.of("text", "Turn on two-step sign-in for admins", "link", "/security"));
        return Map.of("modules", mods, "checklist", checklist, "basis", "Fixed rules from your answers. A person reviews and changes this list before anything is applied. Nothing here is generated by AI.");
    }
    private boolean isOn(OpsContext.Ctx c, String m) { return configs.findByWorkspaceId(c.org()).map(w -> w.getFeatureFlags() == null || !Boolean.FALSE.equals(w.getFeatureFlags().get(m))).orElse(true); }
    /** Switches the modules in `enable` on and those in `disable` off. It records what each was before so it can be undone. Data is never touched. */
    public Map<String, Object> apply(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Set<String> en = new LinkedHashSet<>(), dis = new LinkedHashSet<>(); for (Object o : listOf(b.get("enable"))) en.add(str(o)); for (Object o : listOf(b.get("disable"))) dis.add(str(o));
        for (String k : concat(en, dis)) if (!CATALOG.containsKey(k)) throw OpsException.invalid("UNKNOWN_MODULE", "Unknown module " + k + ".");
        for (String k : en) if (dis.contains(k)) throw OpsException.invalid("CONFLICT", k + " is in both lists.");
        if (dis.contains("secgov") && !yes(b, "confirmSecGovOff")) throw OpsException.conflict("CONFIRM_REQUIRED", "Turning off Security and governance also hides policies, incidents and approvals. Confirm to continue.");
        WorkspaceConfig w = configs.findByWorkspaceId(c.org()).orElseGet(() -> { WorkspaceConfig n = new WorkspaceConfig(); n.setWorkspaceId(c.org()); return n; });
        Map<String, Boolean> flags = w.getFeatureFlags() == null ? new HashMap<>() : new HashMap<>(w.getFeatureFlags()); Document before = new Document();
        for (String k : concat(en, dis)) before.put(k, !Boolean.FALSE.equals(flags.get(k)));
        for (String k : en) flags.put(k, true); for (String k : dis) flags.put(k, false); w.setFeatureFlags(flags); configs.save(w);
        Document d = new Document("answers", b.get("answers")).append("enabled", new ArrayList<>(en)).append("disabled", new ArrayList<>(dis)).append("before", before).append("status", "APPLIED").append("appliedBy", c.email()); store.insert(c, "cm_setup", d); store.audit(c, "command", "setup", d.getString("_id"), "APPLIED", en.size() + " on, " + dis.size() + " off"); return OpsStore.view(d);
    }
    public Map<String, Object> undo(OpsContext.Ctx c, String id) {
        c.requireManager(); Document d = store.get(c, "cm_setup", id, "setup"); if (!store.claim(c, "cm_setup", id, List.of("APPLIED"), new Update().set("status", "UNDONE").set("undoneBy", c.email()))) throw OpsException.conflict("NOT_APPLIED", "Already undone.");
        WorkspaceConfig w = configs.findByWorkspaceId(c.org()).orElseThrow(() -> OpsException.notFound("workspace settings")); Map<String, Boolean> flags = new HashMap<>(w.getFeatureFlags() == null ? Map.of() : w.getFeatureFlags()); Document before = d.get("before", Document.class); for (String k : before.keySet()) flags.put(k, before.getBoolean(k)); w.setFeatureFlags(flags); configs.save(w); return OpsStore.view(store.get(c, "cm_setup", id, "setup"));
    }
    public List<Map<String, Object>> setups(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, "cm_setup", null, Sort.by(Sort.Direction.DESC, "createdAt"), 30)); }
    private static List<?> listOf(Object o) { return o instanceof List<?> l ? l : List.of(); }
    private static Set<String> concat(Set<String> a, Set<String> b) { Set<String> s = new LinkedHashSet<>(a); s.addAll(b); return s; }

    // ───────────── attention feed ─────────────
    record Rule(String module, String label, String coll, Criteria crit, String link, boolean managerOnly) {}
    List<Rule> rules() {
        String today = LocalDate.now().toString();
        return List.of(
                new Rule("expense", "Expense claims waiting for a decision", "exp_claims", Criteria.where("status").is("SUBMITTED"), "/expenses", true),
                new Rule("subscriptions", "Subscription invoices past their due date", "sb_invoices", Criteria.where("status").is("OPEN").and("dueOn").lt(today), "/subscriptions", true),
                new Rule("subscriptions", "Subscriptions with a failed payment", "sb_subs", Criteria.where("status").is("PAST_DUE"), "/subscriptions", true),
                new Rule("fieldservice", "Field jobs not yet scheduled", "fs_jobs", Criteria.where("status").is("NEW"), "/fieldservice", true),
                new Rule("devqa", "New bugs to triage", "dq_issues", Criteria.where("type").is("BUG").and("status").is("NEW"), "/devqa", true),
                new Rule("devqa", "Open production incidents", "dq_incidents", Criteria.where("status").in("OPEN", "MITIGATED"), "/devqa", true),
                new Rule("secgov", "Temporary access waiting for approval", "sg_grants", Criteria.where("status").is("REQUESTED"), "/secgov", true),
                new Rule("secgov", "Sensitive-operation approvals waiting", "sg_approvals", Criteria.where("status").is("PENDING"), "/secgov", true),
                new Rule("secgov", "Privacy requests past their due date", "sg_privacy", Criteria.where("status").nin("COMPLETED", "REJECTED").and("dueOn").lt(today), "/secgov", true),
                new Rule("secgov", "Security incidents not closed", "sg_incidents", Criteria.where("status").ne("CLOSED"), "/secgov", true),
                new Rule("procurement", "Purchase orders waiting for approval", "prc_orders", Criteria.where("status").is("PENDING_APPROVAL"), "/procurement", true),
                new Rule("hr", "Leave requests waiting for a decision", "hr_leave_requests", Criteria.where("status").is("PENDING"), "/hr", true),
                new Rule("hr", "Employee detail changes waiting for review", "hr_change_requests", Criteria.where("status").is("PENDING"), "/hr", true),
                // older modules (CMD-010): the same fixed, counted rules as above, read from each module's own records
                new Rule("tasks", "Tasks past their due date and not finished", "tasks", Criteria.where("status").nin(com.prowosma.backend.model.Task.FINISHED_STATUSES).and("dueDate").lt(java.time.LocalDateTime.now()), "/tasks", true),
                new Rule("approvals", "Approval requests waiting for a decision", "approval_requests", Criteria.where("status").is("PENDING"), "/approvals", true),
                new Rule("changes", "Change requests submitted and waiting", "change_requests", Criteria.where("status").is("SUBMITTED"), "/changes", true),
                new Rule("raid", "High-impact risks, issues or dependencies still open", "raid_entries", Criteria.where("impact").is("HIGH").and("status").in("OPEN", "IN_PROGRESS"), "/raid", true),
                new Rule("invoicing", "Invoices marked overdue", "invoices", Criteria.where("status").is("OVERDUE"), "/invoices", true),
                new Rule("crm", "Support tickets still open", "crm_tickets", Criteria.where("status").in("OPEN", "NEW"), "/crm/support", true),
                new Rule("crm", "Support tickets past their resolution deadline", "crm_tickets", Criteria.where("status").nin("RESOLVED", "CLOSED").and("resolutionDueAt").lt(java.time.Instant.now()), "/crm/support", true),
                new Rule("crm", "Quotes sent and past their valid-until date", "crm_quotes", Criteria.where("status").is("SENT").and("validUntil").lt(LocalDate.now()), "/crm/quotes", true),
                new Rule("subscriptions", "Subscriptions renewing within a week are billed by the run", "sb_subs", Criteria.where("status").is("ACTIVE").and("currentPeriodEnd").lte(LocalDate.now().plusDays(7).toString()), "/subscriptions", true));
    }
    public Map<String, Object> attention(OpsContext.Ctx c) {
        List<Map<String, Object>> items = new ArrayList<>(); int total = 0;
        for (Rule r : rules()) { if (r.managerOnly() && !c.manager()) continue; if (!isOn(c, r.module())) continue; long n = mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).andOperator(r.crit())), r.coll()); if (n > 0) { items.add(Map.of("module", r.module(), "text", r.label(), "count", n, "link", r.link())); total += n; } }
        for (Document p : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("status").is("PUBLISHED")), Document.class, "sg_policies")) if (!mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + p.getString("_id") + ":" + p.getInteger("version") + ":" + c.email())), "sg_acks")) { items.add(Map.of("module", "secgov", "text", "Policy to read: " + p.getString("title"), "count", 1, "link", "/secgov")); total++; }
        return Map.of("total", total, "items", items, "note", "Only modules that are switched on, and only what you are allowed to see.");
    }
    /** Up to `perRule` example records behind each attention line, for citations. Same gates as the feed: switched-on modules, manager-only rules only for managers. */
    List<Map<String, Object>> evidence(OpsContext.Ctx c, int perRule) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Rule r : rules()) {
            if (r.managerOnly() && !c.manager()) continue; if (!isOn(c, r.module())) continue;
            Query q = Query.query(Criteria.where("organizationId").is(c.org()).andOperator(r.crit())).limit(perRule);
            for (Document d : mongo.find(q, Document.class, r.coll())) {
                String label = null; for (String f : new String[]{"title", "name", "subject", "invoiceNumber", "number", "summary"}) if (d.get(f) instanceof String v && !v.isBlank()) { label = v.length() > 120 ? v.substring(0, 120) : v; break; }
                Map<String, Object> m = new LinkedHashMap<>(); m.put("module", r.module()); m.put("rule", r.label()); m.put("collection", r.coll()); m.put("recordId", String.valueOf(d.get("_id"))); m.put("record", label == null ? String.valueOf(d.get("_id")) : label); m.put("link", r.link());
                if (d.get("status") != null) m.put("status", String.valueOf(d.get("status")));
                out.add(m);
            }
        }
        return out;
    }
    /** Fixed thresholds so people can see why an area is amber or red. */
    public Map<String, Object> health(OpsContext.Ctx c) {
        c.requireManager(); Map<String, Object> a = attention(c); List<Map<String, Object>> out = new ArrayList<>(); @SuppressWarnings("unchecked") List<Map<String, Object>> items = (List<Map<String, Object>>) a.get("items");
        Map<String, Long> byModule = new TreeMap<>(); for (Map<String, Object> i : items) byModule.merge((String) i.get("module"), (Long) i.get("count"), Long::sum);
        for (var e : byModule.entrySet()) out.add(Map.of("module", e.getKey(), "waiting", e.getValue(), "status", e.getValue() >= 10 ? "RED" : e.getValue() >= 3 ? "AMBER" : "GREEN"));
        return Map.of("areas", out, "rule", "Green: fewer than 3 items waiting. Amber: 3 to 9. Red: 10 or more. Counts only, not a prediction.");
    }
    public Map<String, Object> briefing(OpsContext.Ctx c) {
        Map<String, Object> a = attention(c); @SuppressWarnings("unchecked") List<Map<String, Object>> items = (List<Map<String, Object>>) a.get("items"); List<String> lines = new ArrayList<>();
        for (Map<String, Object> i : items) lines.add(i.get("count") + " " + String.valueOf(i.get("text")).toLowerCase(Locale.ROOT));
        long dec = mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("status").is("ACTIVE")), "cm_decisions");
        return Map.of("date", LocalDate.now().toString(), "greeting", "Here is what needs you today.", "lines", lines, "activeDecisions", dec, "note", "Built when you open it from the records. Nothing is emailed.");
    }

    // ───────────── decisions (organisational memory) ─────────────
    public Map<String, Object> addDecision(OpsContext.Ctx c, Map<String, Object> b) {
        String sup = b.get("supersedes") == null ? null : str(b.get("supersedes")); if (sup != null && !sup.isEmpty()) { Document old = store.get(c, "cm_decisions", sup, "decision"); if (!store.claim(c, "cm_decisions", sup, List.of("ACTIVE"), new Update().set("status", "SUPERSEDED").set("supersededBy", c.email()))) throw OpsException.conflict("NOT_ACTIVE", "That decision is already replaced."); }
        Document d = new Document("title", text(b, "title", 200, true)).append("context", text(b, "context", 3000, false)).append("decision", text(b, "decision", 3000, true)).append("alternatives", text(b, "alternatives", 2000, false)).append("decidedOn", b.get("decidedOn") == null || str(b.get("decidedOn")).isEmpty() ? LocalDate.now().toString() : date(b.get("decidedOn"), "Decided on", false).toString()).append("decidedBy", text(b, "decidedBy", 200, false)).append("tags", Arrays.stream(str(b.get("tags")).split(",")).map(String::trim).filter(s -> !s.isEmpty()).limit(10).toList()).append("status", "ACTIVE").append("supersedes", sup == null || sup.isEmpty() ? null : sup).append("recordedBy", c.email());
        store.insert(c, "cm_decisions", d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> decisions(OpsContext.Ctx c, String q) { Criteria cr = null; if (q != null && !q.isBlank()) { Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE); cr = new Criteria().orOperator(Criteria.where("title").regex(p), Criteria.where("decision").regex(p), Criteria.where("context").regex(p), Criteria.where("tags").regex(p)); } return OpsStore.views(store.list(c, "cm_decisions", cr, Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }

    // ───────────── feedback ─────────────
    public Map<String, Object> addFeedback(OpsContext.Ctx c, Map<String, Object> b) { Document d = new Document("kind", oneOf(b, "kind", Set.of("IDEA", "PROBLEM", "PRAISE"), "IDEA")).append("area", text(b, "area", 80, false)).append("text", text(b, "text", 2000, true)).append("from", c.email()).append("status", "NEW"); store.insert(c, "cm_feedback", d); return OpsStore.view(d); }
    public List<Map<String, Object>> feedback(OpsContext.Ctx c) { return OpsStore.views(store.list(c, "cm_feedback", c.manager() ? null : Criteria.where("from").is(c.email()), Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }
    public Map<String, Object> triage(OpsContext.Ctx c, String id, String status, String reply) { c.requireManager(); String s = oneOf(Map.of("s", status), "s", Set.of("NEW", "ACKNOWLEDGED", "PLANNED", "DONE", "DECLINED"), null); store.get(c, "cm_feedback", id, "feedback"); mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), new Update().set("status", s).set("reply", reply).set("triagedBy", c.email()), "cm_feedback"); return OpsStore.view(store.get(c, "cm_feedback", id, "feedback")); }

    // ───────────── timeline and explanations ─────────────
    public List<Map<String, Object>> timeline(OpsContext.Ctx c, String type, String id) { return store.history(c, type, id); }
    public List<Map<String, Object>> recentActivity(OpsContext.Ctx c, int limit) { c.requireManager(); return OpsStore.views(mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by(Sort.Direction.DESC, "at")).limit(Math.max(1, Math.min(limit, 200))), Document.class, "ops_audit")); }
    private static final Map<String, String> EXPLAIN = new LinkedHashMap<>();
    static {
        EXPLAIN.put("MRR", "Monthly recurring revenue: the monthly price of every active subscription, with yearly plans divided by 12. Trials and paused subscriptions are not counted.");
        EXPLAIN.put("ARR", "Annual recurring revenue: MRR multiplied by 12.");
        EXPLAIN.put("CHURN", "Subscriptions cancelled in the period, shown as recurring revenue lost. It only covers events recorded since the module was first used.");
        EXPLAIN.put("NRR", "Net revenue retention: what the customers you had at the start now pay, including upgrades, downgrades and cancellations, as a share of what they paid at the start. New customers are left out.");
        EXPLAIN.put("LTV", "Lifetime value: average monthly revenue per customer divided by the monthly churn rate. It is an estimate and unreliable with little history.");
        EXPLAIN.put("RUNWAY", "Months of cash left at the current monthly burn: cash divided by net monthly outflow.");
        EXPLAIN.put("BREAK_EVEN", "The sales level where revenue equals fixed costs plus variable costs.");
        EXPLAIN.put("MRP", "Material requirements planning: what you need to buy or make so open work orders have all their parts, from bills of material and stock.");
        EXPLAIN.put("SEPARATION_OF_DUTIES", "A rule that nobody holds two permissions that together would let them approve their own work.");
        EXPLAIN.put("MAKER_CHECKER", "Two people: one prepares a change, a different person approves it.");
        EXPLAIN.put("READINESS", "On the compliance page: implemented controls with current evidence out of applicable controls. It tracks your own entries and is not an audit result.");
    }
    public Map<String, Object> explain(String term) { String k = term == null ? "" : term.trim().toUpperCase(Locale.ROOT).replace(' ', '_'); String t = EXPLAIN.get(k); if (t == null) return Map.of("known", EXPLAIN.keySet(), "found", false); return Map.of("term", k, "found", true, "meaning", t, "fixed", "This is a fixed definition, not generated."); }

    /** What this product does not do. Shown on the page so nobody assumes more than exists. */
    public List<Map<String, String>> notBuilt() {
        return List.of(
                Map.of("item", "Automatic process generation", "state", "NOT_BUILT", "note", "The guide recommends modules from rules. It does not design processes or write code."),
                Map.of("item", "Self-repair assistant", "state", "PARTIAL", "note", "Diagnostics only: read-only checks with a written proposal, steps, a test and a rollback for a person to carry out. Nothing is changed by the product, and there is no way to ask it to."),
                Map.of("item", "Smart follow-up engine", "state", "PARTIAL", "note", "Follow-ups are suggested from counted rules and kept per person (done, snooze, dismiss). Nothing is sent: no e-mail, message or reminder goes out by itself, and no AI writes them."),
                Map.of("item", "Digital twin", "state", "PARTIAL", "note", "Planning scenarios cover what-if numbers. There is no live model of the whole business."),
                Map.of("item", "Natural-language questions", "state", "PARTIAL", "note", "Off until a manager switches it on. Read-only, answers only from records you may see, with citations; without a working AI it lists the matching records instead. Not tried with a real model."));
    }
}
