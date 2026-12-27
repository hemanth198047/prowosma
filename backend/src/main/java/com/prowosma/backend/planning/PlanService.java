package com.prowosma.backend.planning;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccReports;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Business planning. Plans hold scenarios; a scenario has drivers (numbers you type) and lines for revenue, expense, hiring and capital spend.
 * A line is either twelve typed monthly amounts, or driver-based: first driver × second driver, growing a typed percent each month.
 * Plans live in their own collections. Actuals for the rolling forecast are typed in, or read from the posted ledger (month by month, with the source shown);
 * an approved plan can be published as the year's budget (collection acc_budgets) and compared with the ledger. Lines can use a small formula language (PlanFormula). An approved plan is locked; change it by making a new version.
 */
@Service
public class PlanService {
    static final String PLANS = "pl_plans", ITEMS = "pl_items", BUDGETS = "acc_budgets";
    static final Set<String> KINDS = Set.of("OBJECTIVE", "INITIATIVE", "RISK", "SWOT", "MARKET");
    private final OpsStore store;
    private final AccReports reports;
    private final AccContext accCtx;

    public PlanService(OpsStore store, AccReports reports, AccContext accCtx) { this.store = store; this.reports = reports; this.accCtx = accCtx; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static BigDecimal m2(BigDecimal b) { return b.setScale(2, RoundingMode.HALF_UP); }
    private static final Set<String> TYPES = Set.of("REVENUE", "EXPENSE", "HIRING", "CAPEX");

    // ───────────── plans ─────────────
    public Map<String, Object> createPlan(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        int year = num(b.get("year"), "Year", 0, false, true).intValue(); if (year < 2000 || year > 2100) throw OpsException.invalid("INVALID_YEAR", "Choose a year between 2000 and 2100.");
        Document d = new Document("name", text(b, "name", 100, true)).append("year", year).append("currency", text(b, "currency", 3, true).toUpperCase(Locale.ROOT)).append("openingCash", dec(Optional.ofNullable(num(b.get("openingCash"), "Opening cash", 2, true, false)).orElse(BigDecimal.ZERO))).append("startMonth", Optional.ofNullable(num(b.get("startMonth"), "First month of the year", 0, false, false)).map(BigDecimal::intValue).orElse(0)).append("status", "DRAFT").append("version", 1)
                .append("scenarios", new ArrayList<>(List.of(blankScenario("Base")))).append("actuals", new Document()).append("rev", 0);
        if (b.get("copyOf") != null) {
            Document src = store.get(c, PLANS, str(b.get("copyOf")), "plan");
            d.put("scenarios", src.get("scenarios")); d.put("openingCash", src.get("openingCash")); d.put("version", src.getInteger("version", 1) + 1); d.put("previousId", src.getString("_id"));
            if (d.getInteger("startMonth") == 0) d.put("startMonth", src.getInteger("startMonth", 1));   // a new version keeps the year's first month unless told otherwise
            if (src.getInteger("year", 0) == year && src.getInteger("startMonth", 1) == d.getInteger("startMonth")) d.put("actuals", src.get("actuals"));   // actuals belong to their own year
        }
        if (d.getInteger("startMonth") == 0) d.put("startMonth", 1);
        if (d.getInteger("startMonth") < 1 || d.getInteger("startMonth") > 12) throw OpsException.invalid("INVALID_MONTH", "The first month of the year is 1 to 12.");
        store.insert(c, PLANS, d);
        return OpsStore.view(d);
    }
    private Document blankScenario(String name) { return new Document("name", name).append("drivers", new Document()).append("lines", new ArrayList<Document>()).append("breakEven", new Document()); }

    public List<Map<String, Object>> plans(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, PLANS, null, Sort.by(Sort.Direction.DESC, "year").and(Sort.by(Sort.Direction.DESC, "version")), 200)) { Map<String, Object> v = OpsStore.view(d); v.remove("scenarios"); out.add(v); }
        return out;
    }
    public Map<String, Object> getPlan(OpsContext.Ctx c, String id) { return OpsStore.view(store.get(c, PLANS, id, "plan")); }

    private Document editable(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan");
        if (!"DRAFT".equals(d.getString("status"))) throw OpsException.conflict("LOCKED", "A plan that has been submitted or approved can't be edited. Make a new version.");
        return d;
    }
    private void savePlan(OpsContext.Ctx c, Document d) {
        int rev = d.getInteger("rev", 0); d.put("rev", rev + 1);
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), d, PLANS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this plan. Reload and try again.");
    }
    private Document scenario(Document plan, String name) { return docs(plan.get("scenarios")).stream().filter(s -> s.getString("name").equals(name)).findFirst().orElseThrow(() -> OpsException.notFound("scenario")); }

    public Map<String, Object> addScenario(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = editable(c, id); String name = text(b, "name", 60, true);
        List<Document> sc = new ArrayList<>(docs(d.get("scenarios"))); if (sc.size() >= 10) throw OpsException.invalid("TOO_MANY", "At most 10 scenarios.");
        if (sc.stream().anyMatch(s -> s.getString("name").equalsIgnoreCase(name))) throw OpsException.conflict("NAME_EXISTS", "That scenario name is taken.");
        Document n = blankScenario(name);
        if (b.get("copyFrom") != null) { Document src = scenario(d, str(b.get("copyFrom"))); n.put("drivers", src.get("drivers")); n.put("lines", src.get("lines")); n.put("breakEven", src.get("breakEven")); if (src.get("team") != null) n.put("team", src.get("team")); }
        sc.add(n); d.put("scenarios", sc); savePlan(c, d); return OpsStore.view(d);
    }

    public Map<String, Object> setDrivers(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        Document d = editable(c, id); Document s = scenario(d, scenario); Document dr = new Document();
        for (Map.Entry<String, Object> e : b.entrySet()) { String k = e.getKey().trim().toLowerCase(Locale.ROOT); if (k.equals("month")) throw OpsException.invalid("INVALID_DRIVER", "\"month\" is reserved for the month number in formulas."); if (!k.matches("[a-z][a-z0-9_]{0,29}")) throw OpsException.invalid("INVALID_DRIVER", "Driver names are lower-case letters, digits and _."); dr.put(k, dec(num(e.getValue(), "Driver " + k, 4, true, false))); }
        if (dr.size() > 40) throw OpsException.invalid("TOO_MANY", "At most 40 drivers.");
        for (Document l : docs(s.get("lines"))) if (l.getString("formula") != null) {   // the formulas must still work with the new numbers
            Map<String, BigDecimal> env = new HashMap<>(); for (String k : dr.keySet()) env.put(k, bd(dr.get(k)));
            try { for (int mo = l.getInteger("startMonth", 1); mo <= 12; mo++) { env.put("month", BigDecimal.valueOf(mo)); PlanFormula.eval(l.getString("formula"), env); } }
            catch (PlanFormula.FormulaException e) { throw OpsException.conflict("FORMULA_BREAKS", "Line \"" + l.getString("name") + "\" would stop working: " + e.getMessage()); }
        }
        s.put("drivers", dr); savePlan(c, d); return OpsStore.view(d);
    }

    public Map<String, Object> setLines(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        Document d = editable(c, id); Document s = scenario(d, scenario); List<Document> out = new ArrayList<>();
        Set<String> drivers = new HashSet<>(((Document) s.get("drivers")).keySet());
        for (Map<String, Object> l : maps(b.get("lines"))) {
            Document x = new Document("type", oneOf(l, "type", TYPES, null)).append("name", text(l, "name", 100, true)).append("department", text(l, "department", 60, false));
            if (l.get("formula") != null && !str(l.get("formula")).isBlank()) {
                String f = str(l.get("formula")).trim();
                try {
                    for (String n : PlanFormula.names(f)) if (!n.equals("month") && !drivers.contains(n)) throw new PlanFormula.FormulaException("\"" + n + "\" is not a driver of this scenario.");
                    Map<String, BigDecimal> env = new HashMap<>(); for (String k : drivers) env.put(k, bd(((Document) s.get("drivers")).get(k)));
                    for (int mo = Math.max(1, Optional.ofNullable(num(l.get("startMonth"), "Start month", 0, true, false)).orElse(BigDecimal.ONE).intValue()); mo <= 12; mo++) { env.put("month", BigDecimal.valueOf(mo)); PlanFormula.eval(f, env); }
                } catch (PlanFormula.FormulaException e) { throw OpsException.invalid("INVALID_FORMULA", "Line \"" + x.getString("name") + "\": " + e.getMessage()); }
                x.append("formula", f).append("startMonth", Optional.ofNullable(num(l.get("startMonth"), "Start month", 0, true, false)).orElse(BigDecimal.ONE).intValue());
            } else if (l.get("driverA") != null && !str(l.get("driverA")).isEmpty()) {
                String a = str(l.get("driverA")).toLowerCase(Locale.ROOT), bb = str(l.get("driverB")).toLowerCase(Locale.ROOT);
                if (!drivers.contains(a) || (!bb.isEmpty() && !drivers.contains(bb))) throw OpsException.invalid("UNKNOWN_DRIVER", "A line uses a driver that isn't defined.");
                x.append("driverA", a).append("driverB", bb.isEmpty() ? null : bb).append("growthPercent", dec(Optional.ofNullable(num(l.get("growthPercent"), "Growth %", 4, true, false)).orElse(BigDecimal.ZERO))).append("startMonth", Optional.ofNullable(num(l.get("startMonth"), "Start month", 0, true, false)).orElse(BigDecimal.ONE).intValue());
            } else {
                List<Object> raw = l.get("monthly") instanceof List<?> li ? new ArrayList<>(li) : List.of(); if (raw.size() != 12) throw OpsException.invalid("INVALID_MONTHS", "Line \"" + x.getString("name") + "\" needs 12 monthly amounts.");
                List<org.bson.types.Decimal128> m = new ArrayList<>(); for (Object o : raw) m.add(dec(num(o, "Amount", 2, true, false)));
                x.append("monthly", m);
            }
            if (l.get("accounts") instanceof List<?> acs && !acs.isEmpty()) {      // the books' accounts this line is read against (codes), so its actuals can come from the ledger
                if ("CAPEX".equals(x.getString("type"))) throw OpsException.invalid("CAPEX_NOT_IN_PL", "Line \"" + x.getString("name") + "\": capital spend is not in the profit and loss, so it can't be read from it.");
                List<String> codes = new ArrayList<>();
                for (Object o : acs) {
                    String code = str(o).trim();
                    if (code.isEmpty() || code.length() > 20 || codes.contains(code)) throw OpsException.invalid("INVALID_ACCOUNT", "Line \"" + x.getString("name") + "\": give each account code once.");
                    Document acct = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(code)), Document.class, "acc_accounts");
                    if (acct == null) throw OpsException.invalid("UNKNOWN_ACCOUNT", "Line \"" + x.getString("name") + "\": no account " + code + " in the books.");
                    if (Boolean.TRUE.equals(acct.getBoolean("group"))) throw OpsException.invalid("GROUP_ACCOUNT", "Line \"" + x.getString("name") + "\": " + code + " is a group heading; name the accounts under it.");
                    String want = "REVENUE".equals(x.getString("type")) ? "INCOME" : "EXPENSE";
                    if (!want.equals(acct.getString("rootType"))) throw OpsException.invalid("WRONG_ACCOUNT_TYPE", "Line \"" + x.getString("name") + "\": " + code + " is not an " + want.toLowerCase(Locale.ROOT) + " account, so it can't be read for a " + x.getString("type").toLowerCase(Locale.ROOT) + " line.");
                    for (Document earlier : out) if (earlier.get("accounts") instanceof List<?> el && el.contains(code)) throw OpsException.invalid("ACCOUNT_TWICE", "Account " + code + " is on two lines, so its actual would be counted twice.");
                    codes.add(code);
                }
                if (codes.size() > 20) throw OpsException.invalid("TOO_MANY", "At most 20 accounts on a line.");
                x.append("accounts", codes);
            }
            if (x.getString("type").equals("HIRING")) x.append("headcount", Optional.ofNullable(num(l.get("headcount"), "Headcount", 0, true, false)).orElse(BigDecimal.ONE).intValue()).append("startMonth", Optional.ofNullable(num(l.get("startMonth"), "Start month", 0, true, false)).orElse(BigDecimal.ONE).intValue());
            out.add(x);
        }
        if (out.size() > 200) throw OpsException.invalid("TOO_MANY", "At most 200 lines.");
        s.put("lines", out); savePlan(c, d); return OpsStore.view(d);
    }

    /** People already in each department at the start of the year (hiring lines add to them); with the hiring lines this is the resource plan. */
    public Map<String, Object> setTeam(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        Document d = editable(c, id); Document s = scenario(d, scenario); Document team = new Document();
        for (Map.Entry<String, Object> e : b.entrySet()) {
            String k = e.getKey().trim(); if (k.isEmpty() || k.length() > 60) throw OpsException.invalid("INVALID_DEPARTMENT", "A department name is 1 to 60 characters.");
            int n = num(e.getValue(), "People in " + k, 0, true, true).intValue(); if (n > 100000) throw OpsException.invalid("INVALID_NUMBER", "Too many people.");
            team.put(k, n);
        }
        if (team.size() > 100) throw OpsException.invalid("TOO_MANY", "At most 100 departments.");
        s.put("team", team); savePlan(c, d); return OpsStore.view(d);
    }

    public Map<String, Object> setBreakEven(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        Document d = editable(c, id); Document s = scenario(d, scenario);
        BigDecimal pct = num(b.get("variableCostPercent"), "Variable cost %", 2, false, false); if (pct.compareTo(BigDecimal.ZERO) < 0 || pct.compareTo(new BigDecimal("100")) >= 0) throw OpsException.invalid("INVALID_PERCENT", "Variable cost is 0 up to under 100 percent of sales.");
        s.put("breakEven", new Document("fixedCostsPerMonth", dec(num(b.get("fixedCostsPerMonth"), "Fixed costs", 2, true, false))).append("variableCostPercent", dec(pct)));
        savePlan(c, d); return OpsStore.view(d);
    }

    /** Actuals are typed for months already closed (1 to 12); the rolling forecast uses them in place of the plan. */
    public Map<String, Object> setActual(OpsContext.Ctx c, String id, int month, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan"); if (month < 1 || month > 12) throw OpsException.invalid("INVALID_MONTH", "Month is 1 to 12.");
        Document act = d.get("actuals") instanceof Document a ? a : new Document();
        act.put(String.valueOf(month), new Document("revenue", dec(num(b.get("revenue"), "Revenue", 2, true, false))).append("expense", dec(num(b.get("expense"), "Expenses", 2, true, false))).append("by", c.email()));
        saveActuals(c, d, act); d.put("actuals", act); return OpsStore.view(d);
    }

    /** Changes only the typed and ledger actuals, so an approval or return that lands meanwhile is never undone. */
    private void saveActuals(OpsContext.Ctx c, Document d, Document act) {
        int rev = d.getInteger("rev", 0);
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), new Update().set("actuals", act).set("rev", rev + 1), PLANS).getModifiedCount() != 1)
            throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this plan. Reload and try again.");
        d.put("rev", rev + 1);
    }

    /** The calendar month (year and month) that plan month 1 to 12 falls in: the plan's year starts in its first month, which may be April for a year that runs April to March. */
    static java.time.YearMonth monthOf(Document plan, int planMonth) {
        return java.time.YearMonth.of(plan.getInteger("year"), plan.getInteger("startMonth", 1)).plusMonths(planMonth - 1L);
    }

    // ───────────── the posted ledger ─────────────
    private AccContext.Ctx ledger(OpsContext.Ctx c) { return accCtx.of(c.email()); }

    /**
     * Fills the actuals from the posted ledger: for each month of the plan's year that has ended, revenue is the income total and expense the expense total
     * of the profit and loss for that calendar month (the plan's year starts in its first month, which may not be January). A month someone typed by hand is
     * kept unless {@code overwrite} is true. A month that has no posted income or expense is left empty, and one that was read from the ledger earlier and has
     * since gone back to nothing (entries reversed) is cleared. The plan's currency must be the books' currency.
     */
    public Map<String, Object> actualsFromAccounting(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan");
        boolean overwrite = Boolean.TRUE.equals(b.get("overwrite")) || "true".equals(String.valueOf(b.get("overwrite")));
        int through = b.get("through") == null || str(b.get("through")).isEmpty() ? 12 : num(b.get("through"), "Through month", 0, false, true).intValue();
        if (through < 1 || through > 12) throw OpsException.invalid("INVALID_MONTH", "Month is 1 to 12.");
        Document act = d.get("actuals") instanceof Document a ? a : new Document();
        List<Integer> filled = new ArrayList<>(), keptTyped = new ArrayList<>(), noActivity = new ArrayList<>(), notOver = new ArrayList<>(), cleared = new ArrayList<>();
        try {
            AccContext.Ctx ac = ledger(c);
            for (int mo = 1; mo <= through; mo++) {
                java.time.YearMonth ym = monthOf(d, mo);
                if (!ym.atEndOfMonth().isBefore(java.time.LocalDate.now())) { notOver.add(mo); continue; }
                Document had = act.get(String.valueOf(mo)) instanceof Document x ? x : null;
                boolean fromLedger = had != null && "ACCOUNTING".equals(had.getString("source"));
                if (had != null && !fromLedger && !overwrite) { keptTyped.add(mo); continue; }
                AccReports.ProfitAndLoss pl = reports.profitAndLoss(ac, ym.atDay(1).toString(), ym.atEndOfMonth().toString());
                if (!pl.currency().equalsIgnoreCase(d.getString("currency"))) throw OpsException.conflict("CURRENCY_DIFFERS", "The plan is in " + d.getString("currency") + " but the books are in " + pl.currency() + ".");
                if (pl.income().total().signum() == 0 && pl.expense().total().signum() == 0) {
                    noActivity.add(mo);
                    if (fromLedger) { act.remove(String.valueOf(mo)); cleared.add(mo); }   // do not keep a figure the ledger no longer shows
                    continue;
                }
                act.put(String.valueOf(mo), new Document("revenue", dec(pl.income().total())).append("expense", dec(pl.expense().total())).append("by", c.email()).append("source", "ACCOUNTING").append("readAt", new Date()));
                filled.add(mo);
            }
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        if (!filled.isEmpty() || !cleared.isEmpty()) { saveActuals(c, d, act); store.audit(c, "planning", "plan", id, "ACTUALS_FROM_ACCOUNTING", "months " + filled + (cleared.isEmpty() ? "" : ", cleared " + cleared)); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("filled", filled); out.put("keptTyped", keptTyped); out.put("noActivity", noActivity); out.put("notOver", notOver); out.put("cleared", cleared);
        return out;
    }

    /**
     * Plan against the posted ledger, line by line, for the lines that name their accounts: for each month that has ended, the plan's figure for the line and the profit and loss total of its
     * accounts (income for a revenue line, expenses for expense and hiring lines), with the difference. Revenue and expense in the ledger that no line names are shown apart, so nothing is hidden.
     */
    public Map<String, Object> lineActuals(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan"); Document sc = scenario(d, scenario);
        int through = b == null || b.get("through") == null || str(b.get("through")).isEmpty() ? 12 : num(b.get("through"), "Through month", 0, false, true).intValue();
        if (through < 1 || through > 12) throw OpsException.invalid("INVALID_MONTH", "Month is 1 to 12.");
        List<Document> mapped = new ArrayList<>(); for (Document l : docs(sc.get("lines"))) if (l.get("accounts") instanceof List<?> a && !a.isEmpty()) mapped.add(l);
        if (mapped.isEmpty()) throw OpsException.conflict("NO_MAPPED_LINES", "None of this scenario's lines name the accounts they are read against.");
        List<Map<String, Object>> lines = new ArrayList<>(); Map<String, BigDecimal> unmapped = new LinkedHashMap<>(); unmapped.put("revenue", BigDecimal.ZERO); unmapped.put("expense", BigDecimal.ZERO);
        Map<String, Map<String, BigDecimal>> tot = new LinkedHashMap<>();
        List<String> months = new ArrayList<>(); List<Integer> used = new ArrayList<>();
        try {
            AccContext.Ctx ac = ledger(c);
            for (Document l : mapped) {
                BigDecimal[] planned = lineMonths(l, (Document) sc.get("drivers"), Map.of());
                Map<String, Object> lm = new LinkedHashMap<>(); lm.put("name", l.getString("name")); lm.put("type", l.getString("type")); lm.put("accounts", l.get("accounts")); lm.put("months", new ArrayList<Map<String, Object>>());
                lm.put("planTotal", BigDecimal.ZERO); lm.put("actualTotal", BigDecimal.ZERO); lines.add(lm);
            }
            for (int mo = 1; mo <= through; mo++) {
                java.time.YearMonth ym = monthOf(d, mo);
                if (!ym.atEndOfMonth().isBefore(java.time.LocalDate.now())) continue;       // only months that have ended
                AccReports.ProfitAndLoss pl = reports.profitAndLoss(ac, ym.atDay(1).toString(), ym.atEndOfMonth().toString());
                if (!pl.currency().equalsIgnoreCase(d.getString("currency"))) throw OpsException.conflict("CURRENCY_DIFFERS", "The plan is in " + d.getString("currency") + " but the books are in " + pl.currency() + ".");
                Set<String> claimedRev = new HashSet<>(), claimedExp = new HashSet<>();
                for (int ix = 0; ix < mapped.size(); ix++) {
                    Document l = mapped.get(ix); boolean rev = "REVENUE".equals(l.getString("type"));
                    BigDecimal actual = BigDecimal.ZERO;
                    for (AccReports.StmtRow r : (rev ? pl.income() : pl.expense()).rows()) if (((List<?>) l.get("accounts")).contains(r.code())) { actual = actual.add(r.amount()); (rev ? claimedRev : claimedExp).add(r.code()); }
                    BigDecimal plan = lineMonths(l, (Document) sc.get("drivers"), Map.of())[mo - 1];
                    Map<String, Object> lm = lines.get(ix);
                    @SuppressWarnings("unchecked") List<Map<String, Object>> ml = (List<Map<String, Object>>) lm.get("months");
                    ml.add(new LinkedHashMap<>(Map.of("month", mo, "calendar", ym.toString(), "plan", m2(plan), "actual", m2(actual), "variance", m2(actual.subtract(plan)))));
                    lm.put("planTotal", ((BigDecimal) lm.get("planTotal")).add(plan)); lm.put("actualTotal", ((BigDecimal) lm.get("actualTotal")).add(actual));
                }
                for (AccReports.StmtRow r : pl.income().rows()) if (!claimedRev.contains(r.code())) unmapped.merge("revenue", r.amount(), BigDecimal::add);
                for (AccReports.StmtRow r : pl.expense().rows()) if (!claimedExp.contains(r.code())) unmapped.merge("expense", r.amount(), BigDecimal::add);
                used.add(mo);
            }
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        for (Map<String, Object> lm : lines) { BigDecimal p = (BigDecimal) lm.get("planTotal"), a = (BigDecimal) lm.get("actualTotal"); lm.put("planTotal", m2(p)); lm.put("actualTotal", m2(a)); lm.put("variance", m2(a.subtract(p))); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenario", sc.getString("name")); out.put("monthsRead", used); out.put("lines", lines);
        out.put("notOnAnyLine", Map.of("revenue", m2(unmapped.get("revenue")), "expense", m2(unmapped.get("expense"))));
        return out;
    }

    /** Publishes one scenario of an approved plan as the budget for its year in the accounting books' budget store, replacing an earlier one for that year. */
    public Map<String, Object> publishBudget(OpsContext.Ctx c, String id, String scenario) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan");
        if (!"APPROVED".equals(d.getString("status"))) throw OpsException.conflict("NOT_APPROVED", "Only an approved plan can become the budget.");
        Document sc = scenario(d, scenario);
        String cur; try { cur = reports.profitAndLoss(ledger(c), monthOf(d, 1).atDay(1).toString(), monthOf(d, 1).atEndOfMonth().toString()).currency(); } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        if (!cur.equalsIgnoreCase(d.getString("currency"))) throw OpsException.conflict("CURRENCY_DIFFERS", "The plan is in " + d.getString("currency") + " but the books are in " + cur + ".");
        @SuppressWarnings("unchecked") List<Map<String, Object>> months = (List<Map<String, Object>>) compute(d, sc, Map.of(), false).get("months");
        List<Document> rows = new ArrayList<>();
        for (Map<String, Object> m : months) rows.add(new Document("month", m.get("month")).append("calendar", m.get("calendar")).append("revenue", dec((BigDecimal) m.get("revenue"))).append("expense", dec((BigDecimal) m.get("expense"))).append("capex", dec((BigDecimal) m.get("capex"))));
        String key = c.org() + ":" + d.getInteger("year");
        Document old = store.mongo().findOne(Query.query(Criteria.where("_id").is(key)), Document.class, BUDGETS);
        Document doc = new Document("_id", key).append("organizationId", c.org()).append("year", d.getInteger("year")).append("planId", id).append("planName", d.getString("name")).append("planVersion", d.getInteger("version", 1))
                .append("scenario", scenario).append("currency", cur).append("months", rows).append("publishedBy", c.email()).append("publishedAt", new Date()).append("replaced", old == null ? 0 : old.getInteger("replaced", 0) + 1);
        store.mongo().save(doc, BUDGETS);
        store.audit(c, "planning", "plan", id, "BUDGET_PUBLISHED", scenario + (old == null ? "" : " (replaced " + old.getString("planName") + " v" + old.getInteger("planVersion", 1) + ")"));
        return OpsStore.view(doc);
    }

    /** The published budget of the plan's year against the posted ledger (the same figures the accounting report shows). */
    public Map<String, Object> budgetVsActual(OpsContext.Ctx c, String id) {
        Document d = store.get(c, PLANS, id, "plan");
        try {
            Map<String, Object> out = new LinkedHashMap<>(reports.budgetVsActual(ledger(c), d.getInteger("year")));
            out.put("fromThisPlan", id.equals(out.get("planId")));
            return out;
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
    }

    // ───────────── calculation ─────────────
    private BigDecimal[] lineMonths(Document line, Document drivers, Map<String, BigDecimal> override) {
        BigDecimal[] m = new BigDecimal[12];
        if (line.getString("formula") != null) {
            Map<String, BigDecimal> env = new HashMap<>();
            for (String k : drivers.keySet()) env.put(k, override.containsKey(k) ? override.get(k) : bd(drivers.get(k)));
            int start = line.getInteger("startMonth", 1);
            for (int i = 0; i < 12; i++) {
                if (i + 1 < start) { m[i] = BigDecimal.ZERO; continue; }
                env.put("month", BigDecimal.valueOf(i + 1));
                try { m[i] = PlanFormula.eval(line.getString("formula"), env); }
                catch (PlanFormula.FormulaException e) { throw OpsException.conflict("FORMULA_ERROR", "Line \"" + line.getString("name") + "\": " + e.getMessage()); }
            }
        } else if (line.get("monthly") != null) { List<?> l = (List<?>) line.get("monthly"); for (int i = 0; i < 12; i++) m[i] = bd(l.get(i)); }
        else {
            BigDecimal a = override.containsKey(line.getString("driverA")) ? override.get(line.getString("driverA")) : bd(drivers.get(line.getString("driverA")));
            BigDecimal b = line.getString("driverB") == null ? BigDecimal.ONE : (override.containsKey(line.getString("driverB")) ? override.get(line.getString("driverB")) : bd(drivers.get(line.getString("driverB"))));
            BigDecimal g = BigDecimal.ONE.add(bd(line.get("growthPercent")).divide(new BigDecimal("100"), 8, RoundingMode.HALF_UP)); int start = line.getInteger("startMonth", 1); BigDecimal f = BigDecimal.ONE;
            for (int i = 0; i < 12; i++) { if (i + 1 < start) m[i] = BigDecimal.ZERO; else { m[i] = a.multiply(b).multiply(f); f = f.multiply(g); } }
        }
        if ("HIRING".equals(line.getString("type"))) { int start = line.getInteger("startMonth", 1), hc = line.getInteger("headcount", 1); for (int i = 0; i < 12; i++) m[i] = i + 1 < start ? BigDecimal.ZERO : m[i].multiply(BigDecimal.valueOf(hc)); }
        return m;
    }

    Map<String, Object> compute(Document plan, Document sc, Map<String, BigDecimal> override, boolean useActuals) {
        BigDecimal[] rev = zeros(), exp = zeros(), hire = zeros(), capex = zeros();
        Map<String, BigDecimal[][]> byDept = new TreeMap<>(); Map<String, int[]> heads = new TreeMap<>();
        Document team = sc.get("team") instanceof Document t0 ? t0 : new Document();
        for (String dp : team.keySet()) { int[] h = new int[12]; Arrays.fill(h, team.getInteger(dp, 0)); heads.put(dp, h); }
        for (Document l : docs(sc.get("lines"))) {
            BigDecimal[] m = lineMonths(l, (Document) sc.get("drivers"), override); BigDecimal[] t = switch (l.getString("type")) { case "REVENUE" -> rev; case "EXPENSE" -> exp; case "HIRING" -> hire; default -> capex; };
            for (int i = 0; i < 12; i++) t[i] = t[i].add(m[i]);
            String dept = l.getString("department") == null || l.getString("department").isBlank() ? "Unassigned" : l.getString("department");
            BigDecimal[][] dd = byDept.computeIfAbsent(dept, k -> new BigDecimal[][]{zeros(), zeros(), zeros()});
            int slot = switch (l.getString("type")) { case "REVENUE" -> 0; case "CAPEX" -> 2; default -> 1; };
            for (int i = 0; i < 12; i++) dd[slot][i] = dd[slot][i].add(m[i]);
            if ("HIRING".equals(l.getString("type"))) { int[] h = heads.computeIfAbsent(dept, k -> new int[12]); for (int i = 0; i < 12; i++) if (i + 1 >= l.getInteger("startMonth", 1)) h[i] += l.getInteger("headcount", 1); }
        }
        Document act = plan.get("actuals") instanceof Document a ? a : new Document();
        List<Map<String, Object>> months = new ArrayList<>(); BigDecimal cash = bd(plan.get("openingCash")), tr = BigDecimal.ZERO, te = BigDecimal.ZERO, tn = BigDecimal.ZERO, burn = BigDecimal.ZERO; int burnMonths = 0, runway = -1;
        for (int i = 0; i < 12; i++) {
            BigDecimal r = rev[i], e = exp[i].add(hire[i]); boolean actual = false;
            if (useActuals && act.get(String.valueOf(i + 1)) instanceof Document a) { r = bd(a.get("revenue")); e = bd(a.get("expense")); actual = true; }
            BigDecimal net = r.subtract(e).subtract(capex[i]); cash = cash.add(net); tr = tr.add(r); te = te.add(e.add(capex[i])); tn = tn.add(net);
            if (net.signum() < 0) { burn = burn.add(net.negate()); burnMonths++; }
            if (cash.signum() < 0 && runway < 0) runway = i;
            Map<String, Object> mm = new LinkedHashMap<>(); mm.put("month", i + 1); mm.put("calendar", monthOf(plan, i + 1).toString()); mm.put("revenue", m2(r)); mm.put("expense", m2(e)); mm.put("capex", m2(capex[i])); mm.put("net", m2(net)); mm.put("cash", m2(cash)); mm.put("actual", actual); months.add(mm);
        }
        List<Map<String, Object>> departments = new ArrayList<>();
        for (Map.Entry<String, BigDecimal[][]> e : byDept.entrySet()) {
            BigDecimal r = BigDecimal.ZERO, x = BigDecimal.ZERO, k = BigDecimal.ZERO; List<Map<String, Object>> dm = new ArrayList<>();
            for (int i = 0; i < 12; i++) { r = r.add(e.getValue()[0][i]); x = x.add(e.getValue()[1][i]); k = k.add(e.getValue()[2][i]); dm.add(Map.of("month", i + 1, "revenue", m2(e.getValue()[0][i]), "expense", m2(e.getValue()[1][i]), "capex", m2(e.getValue()[2][i]))); }
            Map<String, Object> dr = new LinkedHashMap<>(); dr.put("department", e.getKey()); dr.put("revenue", m2(r)); dr.put("expense", m2(x)); dr.put("capex", m2(k)); dr.put("net", m2(r.subtract(x).subtract(k))); dr.put("months", dm); departments.add(dr);
        }
        List<Map<String, Object>> headcount = new ArrayList<>();
        for (Map.Entry<String, int[]> e : heads.entrySet()) { List<Integer> hm = new ArrayList<>(); for (int v : e.getValue()) hm.add(v); headcount.add(Map.of("department", e.getKey(), "months", hm, "atYearEnd", e.getValue()[11])); }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("departments", departments); out.put("headcount", headcount); out.put("months", months); out.put("revenue", m2(tr)); out.put("expense", m2(te)); out.put("net", m2(tn)); out.put("endingCash", m2(cash));
        out.put("cashRunsOutInMonth", runway < 0 ? null : runway + 1);
        out.put("averageMonthlyBurn", burnMonths == 0 ? null : m2(burn.divide(BigDecimal.valueOf(burnMonths), 2, RoundingMode.HALF_UP)));
        out.put("runwayMonthsAtAverageBurn", burnMonths == 0 || burn.signum() == 0 || bd(plan.get("openingCash")).signum() <= 0 ? null : bd(plan.get("openingCash")).divide(burn.divide(BigDecimal.valueOf(burnMonths), 6, RoundingMode.HALF_UP), 1, RoundingMode.HALF_UP));
        Document be = sc.get("breakEven") instanceof Document x && !x.isEmpty() ? x : null;
        if (be != null) { BigDecimal cm = BigDecimal.ONE.subtract(bd(be.get("variableCostPercent")).divide(new BigDecimal("100"), 8, RoundingMode.HALF_UP)); out.put("breakEvenRevenuePerMonth", m2(bd(be.get("fixedCostsPerMonth")).divide(cm, 2, RoundingMode.HALF_UP))); }
        return out;
    }
    private static BigDecimal[] zeros() { BigDecimal[] z = new BigDecimal[12]; Arrays.fill(z, BigDecimal.ZERO); return z; }

    public Map<String, Object> result(OpsContext.Ctx c, String id, String scenario, boolean forecast) {
        Document p = store.get(c, PLANS, id, "plan"); return compute(p, scenario(p, scenario), Map.of(), forecast);
    }

    public List<Map<String, Object>> compare(OpsContext.Ctx c, String id) {
        Document p = store.get(c, PLANS, id, "plan"); List<Map<String, Object>> out = new ArrayList<>();
        for (Document s : docs(p.get("scenarios"))) { Map<String, Object> r = compute(p, s, Map.of(), false); out.add(Map.of("scenario", s.getString("name"), "revenue", r.get("revenue"), "expense", r.get("expense"), "net", r.get("net"), "endingCash", r.get("endingCash"), "cashRunsOutInMonth", Optional.ofNullable(r.get("cashRunsOutInMonth")).orElse("never"))); }
        return out;
    }

    /** What happens to the year's net result if one driver moves by the given percentages. */
    public List<Map<String, Object>> sensitivity(OpsContext.Ctx c, String id, String scenario, String driver, String steps) {
        Document p = store.get(c, PLANS, id, "plan"); Document s = scenario(p, scenario); String k = driver.toLowerCase(Locale.ROOT);
        if (!((Document) s.get("drivers")).containsKey(k)) throw OpsException.invalid("UNKNOWN_DRIVER", "That driver isn't defined.");
        BigDecimal base = bd(((Document) s.get("drivers")).get(k)), baseNet = (BigDecimal) compute(p, s, Map.of(), false).get("net");
        List<Map<String, Object>> out = new ArrayList<>();
        for (String st : (steps == null || steps.isBlank() ? "-20,-10,0,10,20" : steps).split(",")) {
            BigDecimal pct; try { pct = new BigDecimal(st.trim()).setScale(2, RoundingMode.HALF_UP); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_STEP", "Steps are percentages such as -10 or 20."); } if (pct.abs().compareTo(new BigDecimal("500")) > 0) throw OpsException.invalid("INVALID_STEP", "Steps are within ±500%.");
            BigDecimal v = base.multiply(BigDecimal.ONE.add(pct.divide(new BigDecimal("100"), 8, RoundingMode.HALF_UP))); BigDecimal net = (BigDecimal) compute(p, s, Map.of(k, v), false).get("net");
            out.add(Map.of("changePercent", pct, "driverValue", v.setScale(4, RoundingMode.HALF_UP), "net", net, "difference", net.subtract(baseNet)));
        }
        return out;
    }

    // ───────────── approval ─────────────
    public Map<String, Object> submit(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan"); if (docs(d.get("scenarios")).stream().allMatch(s -> docs(s.get("lines")).isEmpty())) throw OpsException.invalid("EMPTY_PLAN", "Add some lines before submitting.");
        if (!store.claim(c, PLANS, id, List.of("DRAFT"), new Update().set("status", "SUBMITTED").set("submittedBy", c.email()))) throw OpsException.conflict("NOT_DRAFT", "Only a draft can be submitted.");
        return getPlan(c, id);
    }
    public Map<String, Object> decide(OpsContext.Ctx c, String id, boolean approve, String note) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan"); if (c.email().equalsIgnoreCase(d.getString("submittedBy"))) throw OpsException.conflict("OWN_PLAN", "Someone else must approve a plan you submitted.");
        if (!approve && (note == null || note.trim().length() < 5)) throw OpsException.invalid("REASON_REQUIRED", "Give a reason for sending it back.");
        Update u = approve ? new Update().set("status", "APPROVED").set("approvedBy", c.email()).set("approvedAt", new Date()) : new Update().set("status", "DRAFT").set("returnNote", note.trim());
        if (!store.claim(c, PLANS, id, List.of("SUBMITTED"), u)) throw OpsException.conflict("NOT_SUBMITTED", "That plan isn't waiting for a decision.");
        store.audit(c, "planning", "plan", id, approve ? "APPROVED" : "RETURNED", note); return getPlan(c, id);
    }

    // ───────────── objectives, initiatives, risks, SWOT, market notes ─────────────
    public Map<String, Object> saveItem(OpsContext.Ctx c, String kind, String id, Map<String, Object> b) {
        c.requireManager(); kind = kind.toUpperCase(Locale.ROOT); if (!KINDS.contains(kind)) throw OpsException.invalid("UNKNOWN_KIND", "Unknown kind.");
        Document d = id == null ? new Document("kind", kind) : store.get(c, ITEMS, id, "item");
        d.put("title", text(b, "title", 150, true)); d.put("notes", text(b, "notes", 2000, false)); d.put("owner", text(b, "owner", 100, false)); d.put("planId", text(b, "planId", 80, false));
        if (d.getString("planId") != null) store.get(c, PLANS, d.getString("planId"), "plan");
        switch (kind) {
            case "OBJECTIVE" -> { d.put("targetValue", dec(num(b.get("targetValue"), "Target", 2, true, false) == null ? BigDecimal.ZERO : num(b.get("targetValue"), "Target", 2, true, false))); d.put("currentValue", dec(Optional.ofNullable(num(b.get("currentValue"), "Current", 2, true, false)).orElse(BigDecimal.ZERO))); d.put("unit", text(b, "unit", 20, false)); d.put("dueOn", b.get("dueOn") == null ? null : date(b.get("dueOn"), "Due", false).toString()); }
            case "INITIATIVE" -> { d.put("objectiveId", text(b, "objectiveId", 80, false)); d.put("status", oneOf(b, "status", Set.of("PROPOSED", "ACTIVE", "ON_HOLD", "DONE", "DROPPED"), "PROPOSED")); d.put("budget", dec(Optional.ofNullable(num(b.get("budget"), "Budget", 2, true, false)).orElse(BigDecimal.ZERO))); if (d.getString("objectiveId") != null) { Document o = store.get(c, ITEMS, d.getString("objectiveId"), "objective"); if (!"OBJECTIVE".equals(o.getString("kind"))) throw OpsException.invalid("NOT_AN_OBJECTIVE", "Link an objective."); } }
            case "RISK" -> { int l = num(b.get("likelihood"), "Likelihood", 0, false, true).intValue(), i = num(b.get("impact"), "Impact", 0, false, true).intValue(); if (l < 1 || l > 5 || i < 1 || i > 5) throw OpsException.invalid("INVALID_SCORE", "Likelihood and impact are 1 to 5."); d.put("likelihood", l); d.put("impact", i); d.put("score", l * i); d.put("mitigation", text(b, "mitigation", 1000, false)); d.put("status", oneOf(b, "status", Set.of("OPEN", "MITIGATING", "ACCEPTED", "CLOSED"), "OPEN")); if (l * i >= 15 && d.getString("mitigation") == null) throw OpsException.invalid("MITIGATION_REQUIRED", "A risk scoring 15 or more needs a mitigation plan."); }
            case "SWOT" -> d.put("quadrant", oneOf(b, "quadrant", Set.of("STRENGTH", "WEAKNESS", "OPPORTUNITY", "THREAT"), null));
            default -> d.put("category", oneOf(b, "category", Set.of("COMPETITOR", "SEGMENT", "TREND", "CUSTOMER", "OTHER"), "OTHER"));
        }
        if (id == null) store.insert(c, ITEMS, d); else store.save(ITEMS, d);
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> items(OpsContext.Ctx c, String kind) { return OpsStore.views(store.list(c, ITEMS, Criteria.where("kind").is(kind.toUpperCase(Locale.ROOT)), Sort.by(Sort.Direction.DESC, "createdAt"), 500)); }
    public Map<String, Object> deleteItem(OpsContext.Ctx c, String id) { c.requireManager(); store.get(c, ITEMS, id, "item"); store.delete(c, ITEMS, id); return Map.of("deleted", true); }
}
