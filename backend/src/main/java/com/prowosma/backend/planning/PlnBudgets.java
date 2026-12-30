package com.prowosma.backend.planning;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccReports;
import com.prowosma.backend.accounting.core.AccAction;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * PLN-010 budgets. A budget is annual (one calendar year) or rolling (a window of 1 to 24 months that can be rolled forward). It holds named versions (scenarios). A version's lines are by account with
 * department or cost centre, optional project and item, and an amount per month; a line can be driven by a planning driver. Workflow: a department owner (or a manager) fills their department's lines and submits,
 * finance validates, an authorised approver (accounting admin) approves, which makes that version the one effective baseline and supersedes the earlier one. By default three different people must do the three steps.
 * Any change after approval is a new version with a change note. An approved annual budget is also published to the accounting books' budget store. Variance uses accrual actuals from the ledger by default;
 * the cash basis uses reconciled cash movements and is flagged as awaiting accountant confirmation (KI-119). The ledger carries no department, project or item tags, so actuals compare by account only.
 */
@Service
public class PlnBudgets {
    static final String BUDGETS = "pl_budgets", VERSIONS = "pl_budget_versions", PLANS = "pl_plans", ACC_BUDGETS = "acc_budgets";
    private final OpsStore store; private final AccReports reports; private final AccContext accCtx;
    public PlnBudgets(OpsStore store, AccReports reports, AccContext accCtx) { this.store = store; this.reports = reports; this.accCtx = accCtx; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? new ArrayList<>() : (List<Document>) v; }
    private AccContext.Ctx ledger(OpsContext.Ctx c) { return accCtx.of(c.email()); }
    private static String lc(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }

    private Document budget(OpsContext.Ctx c, String id) { return store.get(c, BUDGETS, id, "budget"); }
    private Document version(OpsContext.Ctx c, Document b, String vid) {
        Document v = store.get(c, VERSIONS, vid, "budget version");
        if (!b.getString("_id").equals(v.getString("budgetId"))) throw OpsException.notFound("budget version");
        return v;
    }
    static List<YearMonth> window(Document holder) {
        YearMonth s = YearMonth.parse(holder.getString("startMonth")); List<YearMonth> out = new ArrayList<>();
        for (int i = 0; i < holder.getInteger("monthsCount", 12); i++) out.add(s.plusMonths(i));
        return out;
    }

    // ───────────── budgets ─────────────
    public List<Map<String, Object>> list(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document b : store.list(c, BUDGETS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 500)) {
            Map<String, Object> m = new LinkedHashMap<>(OpsStore.view(b));
            m.put("versionCount", store.mongo().count(Query.query(Criteria.where("organizationId").is(c.org()).and("budgetId").is(b.getString("_id"))), VERSIONS));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> create(OpsContext.Ctx c, Map<String, Object> body) {
        c.requireManager();
        String type = oneOf(body, "type", Set.of("ANNUAL", "ROLLING"), "ANNUAL");
        String name = text(body, "name", 120, true);
        String legal = Optional.ofNullable(text(body, "legalEntity", 120, false)).orElse(c.org());
        String basis = oneOf(body, "basis", Set.of("ACCRUAL", "CASH"), "ACCRUAL");
        String start; int count;
        if ("ANNUAL".equals(type)) {
            int year; try { year = Integer.parseInt(str(body.get("year"))); } catch (NumberFormatException e) { throw OpsException.invalid("YEAR", "Enter the budget year."); }
            if (year < 2000 || year > 2100) throw OpsException.invalid("YEAR", "Enter a year between 2000 and 2100.");
            start = year + "-01"; count = 12;
        } else {
            try { start = YearMonth.parse(str(body.get("startMonth"))).toString(); } catch (Exception e) { throw OpsException.invalid("START_MONTH", "Enter the first month as YYYY-MM."); }
            try { count = body.get("months") == null ? 12 : Integer.parseInt(str(body.get("months"))); } catch (NumberFormatException e) { throw OpsException.invalid("MONTHS", "Enter the number of months."); }
            if (count < 1 || count > 24) throw OpsException.invalid("MONTHS", "A rolling budget covers 1 to 24 months.");
        }
        BigDecimal alert = Optional.ofNullable(num(body.get("alertPercent"), "Alert percent", 2, false, false)).orElse(new BigDecimal("10"));
        String cur;
        try { cur = reports.profitAndLoss(ledger(c), start + "-01", YearMonth.parse(start).atEndOfMonth().toString()).currency(); } catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        Document b = new Document("name", name).append("type", type).append("startMonth", start).append("monthsCount", count).append("legalEntity", legal).append("currency", cur).append("basis", basis)
                .append("owners", new Document()).append("alertPercent", dec(alert)).append("separateDuties", true).append("effectiveVersionId", null).append("effectiveVersion", null);
        if ("ANNUAL".equals(type)) b.append("year", Integer.parseInt(start.substring(0, 4)));
        store.insert(c, BUDGETS, b);
        store.audit(c, "planning", "budget", b.getString("_id"), "BUDGET_CREATED", name + " (" + type + ")");
        return OpsStore.view(b);
    }

    /** Department owners, alert threshold, basis and the separation-of-duties switch. Managers only; each change is audited. */
    public Map<String, Object> settings(OpsContext.Ctx c, String id, Map<String, Object> body) {
        c.requireManager();
        Document b = budget(c, id);
        if (body.get("owners") instanceof Map<?, ?> o) {
            Document owners = new Document();
            for (Map.Entry<?, ?> e : o.entrySet()) { String dept = str(e.getKey()), mail = lc(str(e.getValue())); if (dept.isEmpty() || dept.length() > 60 || !mail.contains("@")) throw OpsException.invalid("OWNER", "Each department needs an owner e-mail address."); owners.put(dept, mail); }
            b.put("owners", owners);
        }
        if (body.get("alertPercent") != null) b.put("alertPercent", dec(num(body.get("alertPercent"), "Alert percent", 2, false, true)));
        if (body.get("basis") != null) b.put("basis", oneOf(body, "basis", Set.of("ACCRUAL", "CASH"), null));
        if (body.get("separateDuties") instanceof Boolean sd) b.put("separateDuties", sd);
        store.save(BUDGETS, b);
        store.audit(c, "planning", "budget", id, "BUDGET_SETTINGS", "owners/basis/alerts/separation: " + b.get("basis") + ", separateDuties=" + b.get("separateDuties"));
        return OpsStore.view(b);
    }

    public Map<String, Object> get(OpsContext.Ctx c, String id) {
        Document b = budget(c, id);
        Map<String, Object> m = new LinkedHashMap<>(OpsStore.view(b));
        List<Map<String, Object>> vs = new ArrayList<>();
        for (Document v : store.list(c, VERSIONS, Criteria.where("budgetId").is(id), Sort.by("version"), 500)) vs.add(summary(v));
        m.put("versions", vs);
        if ("CASH".equals(b.getString("basis"))) m.put("basisNote", CASH_NOTE);
        return m;
    }

    static final String CASH_NOTE = "Cash-basis actuals use reconciled bank and cash movements. This method is pending an accountant's confirmation (KI-119); don't rely on it for statutory or tax reporting.";

    private Map<String, Object> summary(Document v) {
        Map<String, Object> m = new LinkedHashMap<>(); BigDecimal inc = BigDecimal.ZERO, exp = BigDecimal.ZERO;
        for (Document l : docs(v.get("lines"))) { BigDecimal t = total(l); if ("INCOME".equals(l.getString("rootType"))) inc = inc.add(t); else exp = exp.add(t); }
        m.put("id", v.getString("_id")); m.put("version", v.getInteger("version")); m.put("scenario", v.getString("scenario")); m.put("status", v.getString("status")); m.put("lineCount", docs(v.get("lines")).size());
        m.put("totalIncome", inc.setScale(2, RoundingMode.HALF_UP)); m.put("totalExpense", exp.setScale(2, RoundingMode.HALF_UP)); m.put("changeNote", v.getString("changeNote"));
        m.put("submittedBy", v.getString("submittedBy")); m.put("validatedBy", v.getString("validatedBy")); m.put("approvedBy", v.getString("approvedBy")); m.put("returnReason", v.getString("returnReason")); m.put("basedOnVersion", v.get("basedOnVersion"));
        return m;
    }
    private static BigDecimal total(Document line) { BigDecimal t = BigDecimal.ZERO; for (Object o : (List<?>) line.get("amounts")) t = t.add(bd(o)); return t; }

    public Map<String, Object> getVersion(OpsContext.Ctx c, String id, String vid) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        Map<String, Object> m = new LinkedHashMap<>(summary(v)); m.put("startMonth", v.getString("startMonth")); m.put("monthsCount", v.getInteger("monthsCount"));
        List<Map<String, Object>> lines = new ArrayList<>(); for (Document l : docs(v.get("lines"))) lines.add(OpsStore.view(l));
        m.put("lines", lines); m.put("history", store.history(c, "budget", vid));
        return m;
    }

    // ───────────── versions ─────────────
    public Map<String, Object> newVersion(OpsContext.Ctx c, String id, Map<String, Object> body) {
        Document b = budget(c, id);
        if (!c.manager() && b.get("owners") instanceof Document o && !o.containsValue(lc(c.email()))) throw OpsException.forbidden("Only a manager or a department owner can start a version.");
        String scenario = Optional.ofNullable(text(body, "scenario", 60, false)).orElse("Base");
        String from = text(body, "copyFrom", 80, false);
        Document v = new Document("budgetId", id).append("scenario", scenario).append("status", "DRAFT").append("startMonth", b.getString("startMonth")).append("monthsCount", b.getInteger("monthsCount")).append("lines", new ArrayList<Document>());
        String note = text(body, "changeNote", 500, false);
        if (from != null) {
            Document src = version(c, b, from);
            if (!src.getString("startMonth").equals(b.getString("startMonth")) || src.getInteger("monthsCount") != b.getInteger("monthsCount")) throw OpsException.conflict("WINDOW_DIFFERS", "That version covers a different period.");
            List<Document> copy = new ArrayList<>(); for (Document l : docs(src.get("lines"))) { Document n = Document.parse(l.toJson()); n.put("amounts", new ArrayList<>((List<?>) l.get("amounts"))); n.put("id", UUID.randomUUID().toString()); copy.add(n); }
            v.put("lines", copy); v.put("basedOnVersion", src.getInteger("version"));
            if (List.of("APPROVED", "SUPERSEDED").contains(src.getString("status")) && note == null) throw OpsException.invalid("CHANGE_NOTE", "Say what changes from the approved version.");
        }
        v.put("changeNote", note);
        v.put("version", (int) store.next(c, "budget-version:" + id));
        store.insert(c, VERSIONS, v);
        store.audit(c, "planning", "budget", v.getString("_id"), "VERSION_CREATED", scenario + " v" + v.get("version") + (note == null ? "" : ": " + note));
        return getVersion(c, id, v.getString("_id"));
    }

    /** Rolling budgets: starts a new draft one month on. The first month falls away and a last month is added that repeats the final month's amounts. */
    public Map<String, Object> roll(OpsContext.Ctx c, String id, String vid) {
        c.requireManager();
        Document b = budget(c, id);
        if (!"ROLLING".equals(b.getString("type"))) throw OpsException.conflict("NOT_ROLLING", "Only a rolling budget can be rolled forward.");
        Document src = version(c, b, vid);
        if (!List.of("APPROVED", "SUPERSEDED").contains(src.getString("status"))) throw OpsException.conflict("NOT_APPROVED", "Roll forward from an approved version.");
        String start = YearMonth.parse(src.getString("startMonth")).plusMonths(1).toString();
        List<Document> lines = new ArrayList<>();
        for (Document l : docs(src.get("lines"))) {
            List<Object> a = new ArrayList<>((List<?>) l.get("amounts")); a.remove(0); a.add(a.isEmpty() ? dec(BigDecimal.ZERO) : a.get(a.size() - 1));
            Document n = Document.parse(l.toJson()); n.put("amounts", a); n.put("id", UUID.randomUUID().toString()); lines.add(n);
        }
        Document v = new Document("budgetId", id).append("scenario", src.getString("scenario")).append("status", "DRAFT").append("startMonth", start).append("monthsCount", src.getInteger("monthsCount")).append("lines", lines)
                .append("basedOnVersion", src.getInteger("version")).append("changeNote", "Rolled forward to start " + start).append("version", (int) store.next(c, "budget-version:" + id));
        store.insert(c, VERSIONS, v);
        store.audit(c, "planning", "budget", v.getString("_id"), "VERSION_ROLLED", "start " + start);
        return getVersion(c, id, v.getString("_id"));
    }

    private boolean canEditDept(OpsContext.Ctx c, Document b, String dept) {
        if (c.manager()) return true;
        return dept != null && lc(c.email()).equals(lc(((Document) b.get("owners")).getString(dept)));
    }

    /** Replaces one department's lines (or, for a line with only a cost centre, the lines of that cost centre) in a draft or returned version. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> putLines(OpsContext.Ctx c, String id, String vid, Map<String, Object> body) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        if (!List.of("DRAFT", "RETURNED").contains(v.getString("status"))) throw OpsException.conflict("LOCKED", "This version is " + v.getString("status") + " and can't be edited. Start a new version to change it.");
        String dept = text(body, "department", 60, true);
        if (!canEditDept(c, b, dept)) throw OpsException.forbidden("Only a manager or the owner of " + dept + " can change its lines.");
        if (!(body.get("lines") instanceof List<?> raw)) throw OpsException.invalid("LINES", "Send the lines as a list.");
        if (raw.size() > 500) throw OpsException.invalid("TOO_MANY", "At most 500 lines per department.");
        int n = v.getInteger("monthsCount");
        List<Document> keep = new ArrayList<>(); for (Document l : docs(v.get("lines"))) if (!dept.equals(l.getString("department"))) keep.add(l);
        Map<String, AccAccount> accounts = new HashMap<>();
        for (AccAccount a : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org())), AccAccount.class)) accounts.put(a.getId(), a);
        Set<String> seen = new HashSet<>();
        for (Object o : raw) {
            Map<String, Object> m = (Map<String, Object>) o;
            AccAccount a = accounts.get(str(m.get("accountId")));
            if (a == null || a.isGroup()) throw OpsException.invalid("ACCOUNT", "Choose a posting account from the chart of accounts.");
            if (!List.of("INCOME", "EXPENSE").contains(a.getRootType())) throw OpsException.invalid("ACCOUNT_TYPE", a.getCode() + " is not an income or expense account.");
            Document line = new Document("id", UUID.randomUUID().toString()).append("accountId", a.getId()).append("accountCode", a.getCode()).append("accountName", a.getName()).append("rootType", a.getRootType())
                    .append("department", dept).append("costCentre", text(m, "costCentre", 60, false)).append("project", text(m, "project", 60, false)).append("item", text(m, "item", 60, false));
            if (!seen.add(a.getId() + "|" + line.getString("costCentre") + "|" + line.getString("project") + "|" + line.getString("item"))) throw OpsException.invalid("DUPLICATE_LINE", "Two lines have the same account, cost centre, project and item.");
            if (m.get("driver") instanceof Map<?, ?> d) {
                Document drv = new Document("planId", str(d.get("planId"))).append("scenario", str(d.get("scenario"))).append("name", str(d.get("name"))).append("rate", dec(num(d.get("rate"), "Driver rate", 6, true, true)));
                driverValue(c, drv);
                line.append("driver", drv);
                line.append("amounts", driverAmounts(c, drv, n));
            } else {
                if (!(m.get("amounts") instanceof List<?> am) || am.size() != n) throw OpsException.invalid("AMOUNTS", "Each line needs " + n + " monthly amounts.");
                List<Object> out = new ArrayList<>(); for (Object x : am) out.add(dec(num(x, "Amount", 2, true, true).setScale(2, RoundingMode.HALF_UP)));
                line.append("amounts", out);
            }
            keep.add(line);
        }
        v.put("lines", keep); store.save(VERSIONS, v);
        store.audit(c, "planning", "budget", vid, "LINES_CHANGED", dept + ": " + raw.size() + " lines");
        return getVersion(c, id, vid);
    }

    private BigDecimal driverValue(OpsContext.Ctx c, Document drv) {
        Document plan = store.find(c, PLANS, drv.getString("planId"));
        if (plan == null) throw OpsException.invalid("DRIVER_PLAN", "That planning plan doesn't exist.");
        Document sc = docs(plan.get("scenarios")).stream().filter(s -> s.getString("name").equals(drv.getString("scenario"))).findFirst().orElseThrow(() -> OpsException.invalid("DRIVER_SCENARIO", "That scenario doesn't exist."));
        Object val = ((Document) sc.get("drivers")).get(drv.getString("name"));
        if (val == null) throw OpsException.invalid("DRIVER", "That driver isn't defined in the scenario.");
        return bd(val);
    }
    private List<Object> driverAmounts(OpsContext.Ctx c, Document drv, int n) {
        BigDecimal each = driverValue(c, drv).multiply(bd(drv.get("rate"))).setScale(2, RoundingMode.HALF_UP); List<Object> out = new ArrayList<>(); for (int i = 0; i < n; i++) out.add(dec(each)); return out;
    }

    /** Re-reads the planning drivers that driven lines point at and recalculates those lines (draft or returned versions only). */
    public Map<String, Object> refreshDrivers(OpsContext.Ctx c, String id, String vid) {
        c.requireManager();
        Document b = budget(c, id); Document v = version(c, b, vid);
        if (!List.of("DRAFT", "RETURNED").contains(v.getString("status"))) throw OpsException.conflict("LOCKED", "This version can't be edited.");
        int changed = 0;
        for (Document l : docs(v.get("lines"))) if (l.get("driver") != null) { l.put("amounts", driverAmounts(c, (Document) l.get("driver"), v.getInteger("monthsCount"))); changed++; }
        store.save(VERSIONS, v); store.audit(c, "planning", "budget", vid, "DRIVERS_REFRESHED", changed + " lines");
        Map<String, Object> out = new LinkedHashMap<>(getVersion(c, id, vid)); out.put("refreshed", changed); return out;
    }

    // ───────────── workflow ─────────────
    private boolean ownsAny(OpsContext.Ctx c, Document b, Document v) {
        if (c.manager()) return true;
        for (Document l : docs(v.get("lines"))) if (canEditDept(c, b, l.getString("department"))) return true;
        return false;
    }

    public Map<String, Object> submit(OpsContext.Ctx c, String id, String vid) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        if (!List.of("DRAFT", "RETURNED").contains(v.getString("status"))) throw OpsException.conflict("BAD_STATE", "Only a draft or returned version can be submitted.");
        if (docs(v.get("lines")).isEmpty()) throw OpsException.invalid("NO_LINES", "Add budget lines first.");
        if (!ownsAny(c, b, v)) throw OpsException.forbidden("Only a manager or a department owner with lines in this version can submit it.");
        for (Document l : docs(v.get("lines"))) if (total(l).signum() < 0) throw OpsException.invalid("NEGATIVE", l.getString("accountCode") + " has a negative total.");
        v.put("status", "SUBMITTED"); v.put("submittedBy", c.email()); v.put("submittedAt", new Date()); v.remove("returnReason");
        store.save(VERSIONS, v); store.audit(c, "planning", "budget", vid, "SUBMITTED", null);
        return getVersion(c, id, vid);
    }

    private AccContext.Ctx finance(OpsContext.Ctx c, AccAction needed, String what) {
        try { AccContext.Ctx a = ledger(c); if (!a.role().can(needed)) throw OpsException.forbidden(what); return a; }
        catch (AccException ex) { throw OpsException.forbidden(what); }
    }

    /** Finance validation: every account is a live income or expense account, the version has lines, and the submitter is not the validator. */
    public Map<String, Object> validate(OpsContext.Ctx c, String id, String vid) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        finance(c, AccAction.POST_JOURNAL, "Only finance (an accountant or accounting admin) can validate a budget.");
        if (!"SUBMITTED".equals(v.getString("status"))) throw OpsException.conflict("BAD_STATE", "Only a submitted version can be validated.");
        if (Boolean.TRUE.equals(b.getBoolean("separateDuties")) && lc(c.email()).equals(lc(v.getString("submittedBy")))) throw OpsException.conflict("SAME_PERSON", "The person who submitted the budget can't validate it.");
        Map<String, AccAccount> accounts = new HashMap<>();
        for (AccAccount a : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org())), AccAccount.class)) accounts.put(a.getId(), a);
        for (Document l : docs(v.get("lines"))) { AccAccount a = accounts.get(l.getString("accountId")); if (a == null || a.isGroup()) throw OpsException.conflict("ACCOUNT_GONE", l.getString("accountCode") + " is no longer a posting account. Return the version for correction."); }
        v.put("status", "VALIDATED"); v.put("validatedBy", c.email()); v.put("validatedAt", new Date());
        store.save(VERSIONS, v); store.audit(c, "planning", "budget", vid, "VALIDATED", null);
        return getVersion(c, id, vid);
    }

    public Map<String, Object> returnVersion(OpsContext.Ctx c, String id, String vid, Map<String, Object> body) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        finance(c, AccAction.POST_JOURNAL, "Only finance can return a budget.");
        if (!List.of("SUBMITTED", "VALIDATED").contains(v.getString("status"))) throw OpsException.conflict("BAD_STATE", "Only a submitted or validated version can be returned.");
        String reason = text(body, "reason", 500, true);
        v.put("status", "RETURNED"); v.put("returnReason", reason); v.remove("validatedBy"); v.remove("validatedAt");
        store.save(VERSIONS, v); store.audit(c, "planning", "budget", vid, "RETURNED", reason);
        return getVersion(c, id, vid);
    }

    /** Approval makes this version the one effective baseline. An annual budget is also published to the accounting books' budget store (replacing a budget published for that year earlier). */
    public Map<String, Object> approve(OpsContext.Ctx c, String id, String vid) {
        Document b = budget(c, id); Document v = version(c, b, vid);
        finance(c, AccAction.MANAGE_PERIODS, "Only an accounting administrator can approve and publish a budget.");
        if (!"VALIDATED".equals(v.getString("status"))) throw OpsException.conflict("BAD_STATE", "Finance must validate the version before it can be approved.");
        if (Boolean.TRUE.equals(b.getBoolean("separateDuties")) && (lc(c.email()).equals(lc(v.getString("submittedBy"))) || lc(c.email()).equals(lc(v.getString("validatedBy")))))
            throw OpsException.conflict("SAME_PERSON", "The approver must be someone other than the submitter and the validator.");
        String prev = b.getString("effectiveVersionId");
        if (prev != null) { Document old = store.find(c, VERSIONS, prev); if (old != null) { old.put("status", "SUPERSEDED"); old.put("supersededAt", new Date()); store.save(VERSIONS, old); } }
        v.put("status", "APPROVED"); v.put("approvedBy", c.email()); v.put("approvedAt", new Date());
        store.save(VERSIONS, v);
        b.put("effectiveVersionId", vid); b.put("effectiveVersion", v.getInteger("version")); store.save(BUDGETS, b);
        Map<String, Object> out = new LinkedHashMap<>(getVersion(c, id, vid));
        out.put("publishedToAccounting", false);
        if ("ANNUAL".equals(b.getString("type"))) {
            List<Document> rows = new ArrayList<>(); List<YearMonth> ms = window(v);
            for (int i = 0; i < ms.size(); i++) {
                BigDecimal rev = BigDecimal.ZERO, exp = BigDecimal.ZERO;
                for (Document l : docs(v.get("lines"))) { BigDecimal a = bd(((List<?>) l.get("amounts")).get(i)); if ("INCOME".equals(l.getString("rootType"))) rev = rev.add(a); else exp = exp.add(a); }
                rows.add(new Document("month", i + 1).append("calendar", ms.get(i).toString()).append("revenue", dec(rev)).append("expense", dec(exp)).append("capex", dec(BigDecimal.ZERO)));
            }
            String key = c.org() + ":" + b.getInteger("year");
            Document old = store.mongo().findOne(Query.query(Criteria.where("_id").is(key)), Document.class, ACC_BUDGETS);
            Document doc = new Document("_id", key).append("organizationId", c.org()).append("year", b.getInteger("year")).append("planId", id).append("planName", b.getString("name")).append("planVersion", v.getInteger("version"))
                    .append("scenario", v.getString("scenario")).append("currency", b.getString("currency")).append("months", rows).append("publishedBy", c.email()).append("publishedAt", new Date()).append("replaced", old == null ? 0 : old.getInteger("replaced", 0) + 1);
            store.mongo().save(doc, ACC_BUDGETS);
            out.put("publishedToAccounting", true); if (old != null) out.put("replacedBudgetFrom", old.getString("planName"));
        }
        store.audit(c, "planning", "budget", vid, "APPROVED", "effective baseline v" + v.getInteger("version") + (prev == null ? "" : " (superseded " + prev + ")"));
        return out;
    }

    // ───────────── compare and variance ─────────────
    private static String key(Document l) { return l.getString("accountCode") + " | " + str(l.getString("department")) + " | " + str(l.getString("costCentre")) + " | " + str(l.getString("project")) + " | " + str(l.getString("item")); }

    public Map<String, Object> compare(OpsContext.Ctx c, String id, String a, String bId) {
        Document b = budget(c, id); Document va = version(c, b, a), vb = version(c, b, bId);
        Map<String, BigDecimal> ta = new TreeMap<>(), tb = new TreeMap<>();
        for (Document l : docs(va.get("lines"))) ta.merge(key(l), total(l), BigDecimal::add);
        for (Document l : docs(vb.get("lines"))) tb.merge(key(l), total(l), BigDecimal::add);
        Set<String> keys = new TreeSet<>(ta.keySet()); keys.addAll(tb.keySet());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String k : keys) { BigDecimal x = ta.getOrDefault(k, BigDecimal.ZERO), y = tb.getOrDefault(k, BigDecimal.ZERO); if (x.compareTo(y) != 0) { Map<String, Object> r = new LinkedHashMap<>(); r.put("line", k); r.put("from", x.setScale(2, RoundingMode.HALF_UP)); r.put("to", y.setScale(2, RoundingMode.HALF_UP)); r.put("change", y.subtract(x).setScale(2, RoundingMode.HALF_UP)); rows.add(r); } }
        return Map.of("from", va.getInteger("version"), "to", vb.getInteger("version"), "changes", rows);
    }

    /** Budget against actuals, by account, for the months of the version that have ended. Variance alerts list the accounts beyond the budget's alert percentage. */
    public Map<String, Object> variance(OpsContext.Ctx c, String id, String vid) {
        Document b = budget(c, id);
        String use = vid != null ? vid : b.getString("effectiveVersionId");
        if (use == null) throw OpsException.conflict("NO_BASELINE", "No version has been approved yet.");
        Document v = version(c, b, use);
        List<YearMonth> ms = window(v); LocalDate today = LocalDate.now();
        List<YearMonth> done = new ArrayList<>(); for (YearMonth m : ms) if (m.atEndOfMonth().isBefore(today)) done.add(m);
        Map<String, BigDecimal> budget = new LinkedHashMap<>(), actual = new HashMap<>(); Map<String, Document> acct = new LinkedHashMap<>();
        for (Document l : docs(v.get("lines"))) {
            BigDecimal sum = BigDecimal.ZERO; for (int i = 0; i < ms.size(); i++) if (done.contains(ms.get(i))) sum = sum.add(bd(((List<?>) l.get("amounts")).get(i)));
            budget.merge(l.getString("accountId"), sum, BigDecimal::add); acct.putIfAbsent(l.getString("accountId"), l);
        }
        boolean cash = "CASH".equals(b.getString("basis"));
        if (!done.isEmpty()) {
            String from = done.get(0).atDay(1).toString(), to = done.get(done.size() - 1).atEndOfMonth().toString();
            try { Map<String, BigDecimal> act = cash ? reports.cashByAccount(ledger(c), from, to) : reports.accrualByAccount(ledger(c), from, to); for (String k : budget.keySet()) actual.put(k, act.getOrDefault(k, BigDecimal.ZERO)); }
            catch (AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        }
        BigDecimal threshold = bd(b.get("alertPercent"));
        List<Map<String, Object>> rows = new ArrayList<>(), alerts = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> e : budget.entrySet()) {
            Document l = acct.get(e.getKey()); BigDecimal bu = e.getValue().setScale(2, RoundingMode.HALF_UP), ac = actual.getOrDefault(e.getKey(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP), var = ac.subtract(bu);
            Map<String, Object> r = new LinkedHashMap<>(); r.put("accountId", e.getKey()); r.put("accountCode", l.getString("accountCode")); r.put("accountName", l.getString("accountName")); r.put("rootType", l.getString("rootType"));
            r.put("budget", bu); r.put("actual", ac); r.put("variance", var);
            BigDecimal pct = bu.signum() == 0 ? null : var.multiply(BigDecimal.valueOf(100)).divide(bu, 1, RoundingMode.HALF_UP); r.put("variancePercent", pct);
            boolean unfavourable = "EXPENSE".equals(l.getString("rootType")) ? var.signum() > 0 : var.signum() < 0;
            boolean beyond = pct == null ? ac.signum() != 0 : pct.abs().compareTo(threshold) > 0;
            r.put("alert", beyond && !done.isEmpty()); r.put("unfavourable", unfavourable);
            rows.add(r); if (beyond && !done.isEmpty()) alerts.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("budgetId", id); out.put("versionId", use); out.put("version", v.getInteger("version")); out.put("basis", b.getString("basis")); out.put("monthsCompared", done.size()); out.put("alertPercent", threshold);
        out.put("rows", rows); out.put("alerts", alerts); out.put("currency", b.getString("currency"));
        out.put("dimensions", "Actuals are compared by account. The ledger holds no department, cost centre, project or item tags, so those splits are budget-only.");
        if (cash) out.put("basisNote", CASH_NOTE);
        return out;
    }
}
