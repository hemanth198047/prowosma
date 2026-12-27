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
        Document d = new Document("name", text(b, "name", 100, true)).append("year", year).append("currency", text(b, "currency", 3, true).toUpperCase(Locale.ROOT)).append("openingCash", dec(Optional.ofNullable(num(b.get("openingCash"), "Opening cash", 2, true, false)).orElse(BigDecimal.ZERO))).append("status", "DRAFT").append("version", 1)
                .append("scenarios", new ArrayList<>(List.of(blankScenario("Base")))).append("actuals", new Document()).append("rev", 0);
        if (b.get("copyOf") != null) {
            Document src = store.get(c, PLANS, str(b.get("copyOf")), "plan");
            d.put("scenarios", src.get("scenarios")); d.put("openingCash", src.get("openingCash")); d.put("version", src.getInteger("version", 1) + 1); d.put("previousId", src.getString("_id")); d.put("actuals", src.get("actuals"));
        }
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
        if (b.get("copyFrom") != null) { Document src = scenario(d, str(b.get("copyFrom"))); n.put("drivers", src.get("drivers")); n.put("lines", src.get("lines")); n.put("breakEven", src.get("breakEven")); }
        sc.add(n); d.put("scenarios", sc); savePlan(c, d); return OpsStore.view(d);
    }

    public Map<String, Object> setDrivers(OpsContext.Ctx c, String id, String scenario, Map<String, Object> b) {
        Document d = editable(c, id); Document s = scenario(d, scenario); Document dr = new Document();
        for (Map.Entry<String, Object> e : b.entrySet()) { String k = e.getKey().trim().toLowerCase(Locale.ROOT); if (!k.matches("[a-z][a-z0-9_]{0,29}")) throw OpsException.invalid("INVALID_DRIVER", "Driver names are lower-case letters, digits and _."); dr.put(k, dec(num(e.getValue(), "Driver " + k, 4, false, false))); }
        if (dr.size() > 40) throw OpsException.invalid("TOO_MANY", "At most 40 drivers.");
        for (Document l : docs(s.get("lines"))) if (l.getString("formula") != null) {   // the formulas must still work with the new numbers
            Map<String, BigDecimal> env = new HashMap<>(); for (String k : dr.keySet()) env.put(k, bd(dr.get(k)));
            try { for (int mo = 1; mo <= 12; mo++) { env.put("month", BigDecimal.valueOf(mo)); PlanFormula.eval(l.getString("formula"), env); } }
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
                    for (int mo = 1; mo <= 12; mo++) { env.put("month", BigDecimal.valueOf(mo)); PlanFormula.eval(f, env); }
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
            if (x.getString("type").equals("HIRING")) x.append("headcount", Optional.ofNullable(num(l.get("headcount"), "Headcount", 0, true, false)).orElse(BigDecimal.ONE).intValue()).append("startMonth", Optional.ofNullable(num(l.get("startMonth"), "Start month", 0, true, false)).orElse(BigDecimal.ONE).intValue());
            out.add(x);
        }
        if (out.size() > 200) throw OpsException.invalid("TOO_MANY", "At most 200 lines.");
        s.put("lines", out); savePlan(c, d); return OpsStore.view(d);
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
        d.put("actuals", act); savePlan(c, d); return OpsStore.view(d);
    }

    // ───────────── the posted ledger ─────────────
    private AccContext.Ctx ledger(OpsContext.Ctx c) { return accCtx.of(c.email()); }

    /**
     * Fills the typed-actuals table from the posted ledger: for each month of the plan's year that has ended, revenue is the income total and expense the expense total
     * of the profit and loss for that month. A month someone typed by hand is kept unless {@code overwrite} is true; a month with no posted income or expense is left
     * empty rather than recorded as zero. The plan's currency must be the books' currency.
     */
    public Map<String, Object> actualsFromAccounting(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan");
        int year = d.getInteger("year"); boolean overwrite = Boolean.TRUE.equals(b.get("overwrite")) || "true".equals(String.valueOf(b.get("overwrite")));
        int through = b.get("through") == null || str(b.get("through")).isEmpty() ? 12 : num(b.get("through"), "Through month", 0, false, true).intValue();
        if (through < 1 || through > 12) throw OpsException.invalid("INVALID_MONTH", "Month is 1 to 12.");
        Document act = d.get("actuals") instanceof Document a ? a : new Document();
        List<Integer> filled = new ArrayList<>(), keptTyped = new ArrayList<>(), noActivity = new ArrayList<>(), notOver = new ArrayList<>();
        try {
            AccContext.Ctx ac = ledger(c);
            for (int mo = 1; mo <= through; mo++) {
                java.time.YearMonth ym = java.time.YearMonth.of(year, mo);
                if (!ym.atEndOfMonth().isBefore(java.time.LocalDate.now())) { notOver.add(mo); continue; }
                Document had = act.get(String.valueOf(mo)) instanceof Document x ? x : null;
                if (had != null && !"ACCOUNTING".equals(had.getString("source")) && !overwrite) { keptTyped.add(mo); continue; }
                AccReports.ProfitAndLoss pl = reports.profitAndLoss(ac, ym.atDay(1).toString(), ym.atEndOfMonth().toString());
                if (!pl.currency().equalsIgnoreCase(d.getString("currency"))) throw OpsException.conflict("CURRENCY_DIFFERS", "The plan is in " + d.getString("currency") + " but the books are in " + pl.currency() + ".");
                if (pl.income().total().signum() == 0 && pl.expense().total().signum() == 0) { noActivity.add(mo); continue; }
                act.put(String.valueOf(mo), new Document("revenue", dec(pl.income().total())).append("expense", dec(pl.expense().total())).append("by", c.email()).append("source", "ACCOUNTING").append("readAt", new Date()));
                filled.add(mo);
            }
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        if (!filled.isEmpty()) { d.put("actuals", act); savePlan(c, d); store.audit(c, "planning", "plan", id, "ACTUALS_FROM_ACCOUNTING", "months " + filled); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("filled", filled); out.put("keptTyped", keptTyped); out.put("noActivity", noActivity); out.put("notOver", notOver);
        return out;
    }

    /** Publishes one scenario of an approved plan as the budget for its year in the accounting books' budget store, replacing an earlier one for that year. */
    public Map<String, Object> publishBudget(OpsContext.Ctx c, String id, String scenario) {
        c.requireManager();
        Document d = store.get(c, PLANS, id, "plan");
        if (!"APPROVED".equals(d.getString("status"))) throw OpsException.conflict("NOT_APPROVED", "Only an approved plan can become the budget.");
        Document sc = scenario(d, scenario);
        String cur; try { cur = reports.profitAndLoss(ledger(c), d.getInteger("year") + "-01-01", d.getInteger("year") + "-01-31").currency(); } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        if (!cur.equalsIgnoreCase(d.getString("currency"))) throw OpsException.conflict("CURRENCY_DIFFERS", "The plan is in " + d.getString("currency") + " but the books are in " + cur + ".");
        @SuppressWarnings("unchecked") List<Map<String, Object>> months = (List<Map<String, Object>>) compute(d, sc, Map.of(), false).get("months");
        List<Document> rows = new ArrayList<>();
        for (Map<String, Object> m : months) rows.add(new Document("month", m.get("month")).append("revenue", dec((BigDecimal) m.get("revenue"))).append("expense", dec((BigDecimal) m.get("expense"))).append("capex", dec((BigDecimal) m.get("capex"))));
        String key = c.org() + ":" + d.getInteger("year");
        Document old = store.mongo().findOne(Query.query(Criteria.where("_id").is(key)), Document.class, BUDGETS);
        Document doc = new Document("_id", key).append("organizationId", c.org()).append("year", d.getInteger("year")).append("planId", id).append("planName", d.getString("name")).append("planVersion", d.getInteger("version", 1))
                .append("scenario", scenario).append("currency", cur).append("months", rows).append("publishedBy", c.email()).append("publishedAt", new Date()).append("replaced", old == null ? 0 : old.getInteger("replaced", 0) + 1);
        store.mongo().save(doc, BUDGETS);
        store.audit(c, "planning", "plan", id, "BUDGET_PUBLISHED", scenario + (old == null ? "" : " (replaced " + old.getString("planName") + " v" + old.getInteger("planVersion", 1) + ")"));
        return OpsStore.view(doc);
    }

    /** The published budget of the plan's year against the posted ledger, month by month for the months that have ended. */
    public Map<String, Object> budgetVsActual(OpsContext.Ctx c, String id) {
        Document d = store.get(c, PLANS, id, "plan"); int year = d.getInteger("year");
        Document bud = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + year)), Document.class, BUDGETS);
        if (bud == null) throw OpsException.notFound("budget for " + year);
        List<Map<String, Object>> rows = new ArrayList<>(); BigDecimal bR = BigDecimal.ZERO, aR = BigDecimal.ZERO, bE = BigDecimal.ZERO, aE = BigDecimal.ZERO;
        try {
            AccContext.Ctx ac = ledger(c);
            for (Document m : bud.getList("months", Document.class)) {
                int mo = m.getInteger("month"); java.time.YearMonth ym = java.time.YearMonth.of(year, mo);
                Map<String, Object> r = new LinkedHashMap<>(); r.put("month", mo); r.put("budgetRevenue", m2(bd(m.get("revenue")))); r.put("budgetExpense", m2(bd(m.get("expense"))));
                if (ym.atEndOfMonth().isBefore(java.time.LocalDate.now())) {
                    AccReports.ProfitAndLoss pl = reports.profitAndLoss(ac, ym.atDay(1).toString(), ym.atEndOfMonth().toString());
                    BigDecimal ar = pl.income().total(), ae = pl.expense().total();
                    r.put("actualRevenue", ar); r.put("actualExpense", ae); r.put("revenueVariance", ar.subtract(bd(m.get("revenue")))); r.put("expenseVariance", ae.subtract(bd(m.get("expense"))));
                    bR = bR.add(bd(m.get("revenue"))); bE = bE.add(bd(m.get("expense"))); aR = aR.add(ar); aE = aE.add(ae);
                }
                rows.add(r);
            }
        } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year); out.put("budgetFrom", bud.getString("planName") + " v" + bud.getInteger("planVersion", 1) + ", scenario " + bud.getString("scenario")); out.put("fromThisPlan", id.equals(bud.getString("planId")));
        out.put("currency", bud.getString("currency")); out.put("months", rows);
        out.put("toDate", Map.of("budgetRevenue", m2(bR), "actualRevenue", m2(aR), "budgetExpense", m2(bE), "actualExpense", m2(aE), "revenueVariance", m2(aR.subtract(bR)), "expenseVariance", m2(aE.subtract(bE))));
        return out;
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
        for (Document l : docs(sc.get("lines"))) { BigDecimal[] m = lineMonths(l, (Document) sc.get("drivers"), override); BigDecimal[] t = switch (l.getString("type")) { case "REVENUE" -> rev; case "EXPENSE" -> exp; case "HIRING" -> hire; default -> capex; }; for (int i = 0; i < 12; i++) t[i] = t[i].add(m[i]); }
        Document act = plan.get("actuals") instanceof Document a ? a : new Document();
        List<Map<String, Object>> months = new ArrayList<>(); BigDecimal cash = bd(plan.get("openingCash")), tr = BigDecimal.ZERO, te = BigDecimal.ZERO, tn = BigDecimal.ZERO, burn = BigDecimal.ZERO; int burnMonths = 0, runway = -1;
        for (int i = 0; i < 12; i++) {
            BigDecimal r = rev[i], e = exp[i].add(hire[i]); boolean actual = false;
            if (useActuals && act.get(String.valueOf(i + 1)) instanceof Document a) { r = bd(a.get("revenue")); e = bd(a.get("expense")); actual = true; }
            BigDecimal net = r.subtract(e).subtract(capex[i]); cash = cash.add(net); tr = tr.add(r); te = te.add(e.add(capex[i])); tn = tn.add(net);
            if (net.signum() < 0) { burn = burn.add(net.negate()); burnMonths++; }
            if (cash.signum() < 0 && runway < 0) runway = i;
            Map<String, Object> mm = new LinkedHashMap<>(); mm.put("month", i + 1); mm.put("revenue", m2(r)); mm.put("expense", m2(e)); mm.put("capex", m2(capex[i])); mm.put("net", m2(net)); mm.put("cash", m2(cash)); mm.put("actual", actual); months.add(mm);
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("months", months); out.put("revenue", m2(tr)); out.put("expense", m2(te)); out.put("net", m2(tn)); out.put("endingCash", m2(cash));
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
