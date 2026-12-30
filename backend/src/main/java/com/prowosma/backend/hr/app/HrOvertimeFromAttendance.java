package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrOvertimeApproval;
import com.prowosma.backend.hr.payroll.HrPayroll;
import com.prowosma.backend.hr.payroll.PayAdjustment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;

/**
 * PAY-010: overtime that attendance shows, for a payroll administrator to approve. Attendance only proposes (time beyond the shift's length on a working day, and time worked on a holiday or day off).
 * Approving creates the existing overtime one-off, never more hours than attendance shows, never for yourself, and never twice for the same person and month unless the first was voided.
 */
@Service
public class HrOvertimeFromAttendance {
    static final int MAX_PEOPLE = 1000;
    private final MongoTemplate mongo;
    private final HrAttendanceService att;
    private final org.springframework.beans.factory.ObjectProvider<HrPayroll> payrollProvider;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private HrOvertimeRequests requests;
    private HrPayroll payroll() { return payrollProvider.getObject(); }

    public HrOvertimeFromAttendance(MongoTemplate mongo, HrAttendanceService att, org.springframework.beans.factory.ObjectProvider<HrPayroll> payroll) { this.mongo = mongo; this.att = att; this.payrollProvider = payroll; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String id(String org, String emp, YearMonth m) { return org + ":" + emp + ":" + m; }
    private static BigDecimal quarterHours(long minutes) { return BigDecimal.valueOf(minutes / 15).divide(BigDecimal.valueOf(4)); }

    private static final String POLICY = "hr_overtime_policy";

    /** The workspace's own overtime rule: what multiplier pays working-day overtime and rest-day work, and the least daily overtime that counts. Not a statutory rate. */
    public Map<String, Object> policy(HrContext.Ctx c) {
        payroll().requireAdminAccess(c);
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), org.bson.Document.class, POLICY);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workdayMultiplier", d == null ? null : d.getString("workdayMultiplier")); m.put("restDayMultiplier", d == null ? null : d.getString("restDayMultiplier"));
        m.put("minDailyMinutes", d == null || d.get("minDailyMinutes") == null ? 0 : d.getInteger("minDailyMinutes"));
        return m;
    }

    private static String mult(Map<String, Object> b, String k) {
        String raw = b.get(k) == null ? "" : String.valueOf(b.get(k)).trim();
        try { BigDecimal v = new BigDecimal(raw); if (v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(5)) > 0 || v.stripTrailingZeros().scale() > 2) throw new NumberFormatException(); return v.stripTrailingZeros().toPlainString(); }
        catch (NumberFormatException e) { throw HrException.invalid("INVALID_MULTIPLIER", "Enter the multiplier for " + (k.startsWith("workday") ? "working-day overtime" : "work on holidays and days off") + ", between 1 and 5 with at most 2 decimals."); }
    }

    public Map<String, Object> savePolicy(HrContext.Ctx c, Map<String, Object> b) {
        payroll().requireAdminAccess(c);
        int min;
        try { min = b.get("minDailyMinutes") == null || String.valueOf(b.get("minDailyMinutes")).isBlank() ? 0 : Integer.parseInt(String.valueOf(b.get("minDailyMinutes")).trim()); if (min < 0 || min > 240) throw new NumberFormatException(); }
        catch (NumberFormatException e) { throw HrException.invalid("INVALID_MINIMUM", "The daily minimum is 0 to 240 minutes."); }
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new org.springframework.data.mongodb.core.query.Update().set("workdayMultiplier", mult(b, "workdayMultiplier")).set("restDayMultiplier", mult(b, "restDayMultiplier")).set("minDailyMinutes", min).set("changedBy", c.email()), POLICY);
        return policy(c);
    }

    /** Working-day overtime in minutes, counting only days with at least the policy's daily minimum; and rest-day minutes. */
    @SuppressWarnings("unchecked")
    private long[] minutes(HrEmployee e, YearMonth m, HrAttendanceService.Bulk bulk, int minDaily) {
        long over = 0, rest = 0;
        for (Map<String, Object> d : (List<Map<String, Object>>) att.computeMonth(e, m, bulk).get("days")) {
            long o = d.get("overtimeMinutes") == null ? 0 : ((Number) d.get("overtimeMinutes")).longValue();
            if (o >= Math.max(1, minDaily)) over += o;
            rest += d.get("restDayMinutes") == null ? 0 : ((Number) d.get("restDayMinutes")).longValue();
        }
        return new long[]{over, rest};
    }

    private boolean live(HrOvertimeApproval a) {
        for (String id : a.getAdjustmentIds()) { PayAdjustment adj = mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayAdjustment.class); if (adj != null && !adj.isVoided() && !"REJECTED".equals(adj.getStatus())) return true; }
        return false;
    }

    /** Overtime entered by hand for the month and still counting: it would be paid on top of an approval from attendance. */
    private long manualOvertime(String org, String emp, YearMonth m, HrOvertimeApproval mine) {
        Criteria cr = org(org).and("employeeId").is(emp).and("month").is(m.toString()).and("arrearsKey").is("overtime").and("voided").is(false).and("status").ne("REJECTED");
        if (mine != null && !mine.getAdjustmentIds().isEmpty()) cr = cr.and("_id").nin(mine.getAdjustmentIds());
        return mongo.count(Query.query(cr), PayAdjustment.class);
    }

    /** People whose live approved overtime is now more than attendance shows (a correction, or a higher daily minimum). Payroll won't approve the month while any exist. */
    public List<String> staleApprovals(String org, YearMonth m) {
        List<HrOvertimeApproval> docs = mongo.find(Query.query(org(org).and("month").is(m.toString())), HrOvertimeApproval.class);
        List<String> out = new ArrayList<>(requests == null ? List.of() : requests.staleRequests(org, m));
        if (docs.isEmpty()) return out;
        org.bson.Document pd = mongo.findOne(Query.query(Criteria.where("_id").is(org)), org.bson.Document.class, POLICY);
        int minDaily = pd == null || pd.get("minDailyMinutes") == null ? 0 : pd.getInteger("minDailyMinutes");
        List<String> ids = new ArrayList<>(); for (HrOvertimeApproval a : docs) ids.add(a.getEmployeeId());
        HrAttendanceService.Bulk bulk = att.new Bulk(org, m, ids);
        Map<String, HrEmployee> emps = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(org).and("_id").in(ids)), HrEmployee.class)) emps.put(e.getId(), e);
        for (HrOvertimeApproval a : docs) {
            HrEmployee e = emps.get(a.getEmployeeId());
            if (e == null || !live(a)) continue;
            long[] mins = minutes(e, m, bulk, minDaily);
            if (new BigDecimal(a.getWorkdayHours()).compareTo(quarterHours(mins[0])) > 0 || new BigDecimal(a.getRestDayHours()).compareTo(quarterHours(mins[1])) > 0) out.add(a.getEmployeeId());
        }
        return out;
    }

    /** True when a monthly approval for the person and month still counts (one of its one-offs is live). */
    public boolean hasLiveMonthlyApproval(String org, String emp, YearMonth m) {
        HrOvertimeApproval a = mongo.findOne(Query.query(Criteria.where("_id").is(id(org, emp, m))), HrOvertimeApproval.class);
        return a != null && live(a);
    }

    /** Count of hand-entered overtime one-offs still counting for the person and month. */
    public long manualEntries(String org, String emp, YearMonth m) { return manualOvertime(org, emp, m, null); }

    private static YearMonth month(String raw) {
        try { return YearMonth.parse(raw == null ? "" : raw.trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); }
    }

    public Map<String, Object> proposals(HrContext.Ctx c, String ym) {
        payroll().requireAdminAccess(c);
        YearMonth m = month(ym);
        int minDaily = ((Number) policy(c).get("minDailyMinutes")).intValue();
        Set<String> withShift = new HashSet<>();
        for (com.prowosma.backend.hr.model.HrShiftAssignment a : mongo.find(Query.query(org(c.org()).and("effectiveFrom").lte(m.atEndOfMonth().toString())), com.prowosma.backend.hr.model.HrShiftAssignment.class)) withShift.add(a.getEmployeeId());
        Query q = Query.query(org(c.org()).and("joinDate").lte(m.atEndOfMonth().toString()).and("_id").in(withShift)).with(Sort.by("lastName"));
        long total = mongo.count(q, HrEmployee.class);
        List<HrEmployee> people = mongo.find(q.limit(MAX_PEOPLE), HrEmployee.class);
        List<String> ids = new ArrayList<>(); for (HrEmployee e : people) ids.add(e.getId());
        HrAttendanceService.Bulk bulk = att.new Bulk(c.org(), m, ids);
        Map<String, HrOvertimeApproval> done = new HashMap<>();
        for (HrOvertimeApproval a : mongo.find(Query.query(org(c.org()).and("month").is(m.toString())), HrOvertimeApproval.class)) done.put(a.getEmployeeId(), a);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HrEmployee e : people) {
            if (e.getId().equals(c.employeeId())) continue;       // never your own
            long[] mins = minutes(e, m, bulk, minDaily);
            HrOvertimeApproval a = done.get(e.getId());
            if (mins[0] + mins[1] == 0 && a == null) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeId", e.getId()); r.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
            long manual = manualOvertime(c.org(), e.getId(), m, a); if (manual > 0) r.put("manualOvertimeEntries", manual);
            r.put("workdayMinutes", mins[0]); r.put("restDayMinutes", mins[1]);
            r.put("workdayHours", quarterHours(mins[0]).toPlainString()); r.put("restDayHours", quarterHours(mins[1]).toPlainString());
            if (a != null) {
                boolean voided = !live(a);
                if (!voided && (new BigDecimal(a.getWorkdayHours()).compareTo(quarterHours(mins[0])) > 0 || new BigDecimal(a.getRestDayHours()).compareTo(quarterHours(mins[1])) > 0)) r.put("attendanceNowShowsLess", true);
                if (!voided && (new BigDecimal(a.getWorkdayHours()).compareTo(quarterHours(mins[0])) < 0 || new BigDecimal(a.getRestDayHours()).compareTo(quarterHours(mins[1])) < 0)) r.put("attendanceNowShowsMore", true);
                r.put("approvedWorkdayHours", a.getWorkdayHours()); r.put("approvedRestDayHours", a.getRestDayHours()); r.put("approvedBy", a.getApprovedBy()); r.put("approvalVoided", voided);
            }
            rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", m.toString()); out.put("rows", rows); out.put("truncated", total > MAX_PEOPLE);
        return out;
    }

    private static BigDecimal hoursOf(Map<String, Object> b, String k) {
        if (b.get(k) == null || String.valueOf(b.get(k)).isBlank()) return BigDecimal.ZERO;
        try { BigDecimal h = new BigDecimal(String.valueOf(b.get(k)).trim()); if (h.signum() < 0) throw new NumberFormatException(); return h; }
        catch (NumberFormatException ex) { throw HrException.invalid("INVALID_HOURS", "Hours must be a number, zero or more."); }
    }

    /** Creates one overtime one-off per kind of time approved, at the policy's multipliers. All or nothing: a refused second one-off voids the first. */
    public Map<String, Object> approve(HrContext.Ctx c, Map<String, Object> b) {
        payroll().requireAdminAccess(c);
        String empId = b.get("employeeId") == null ? "" : String.valueOf(b.get("employeeId")).trim();
        YearMonth m = month(b.get("month") == null ? null : String.valueOf(b.get("month")));
        if (empId.equals(c.employeeId())) throw HrException.forbidden("You can't approve overtime for yourself. Ask another payroll administrator.");
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(empId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        Map<String, Object> pol = policy(c);
        if (pol.get("workdayMultiplier") == null) throw HrException.conflict("POLICY_MISSING", "Set the overtime multipliers first.");
        BigDecimal wh = hoursOf(b, "workdayHours"), rh = hoursOf(b, "restDayHours");
        if (wh.signum() == 0 && rh.signum() == 0) throw HrException.invalid("INVALID_HOURS", "Enter the hours to approve.");
        long[] mins = minutes(e, m, att.new Bulk(c.org(), m, List.of(empId)), ((Number) pol.get("minDailyMinutes")).intValue());
        if (mins[0] + mins[1] == 0) throw HrException.conflict("NO_OVERTIME_IN_ATTENDANCE", "Attendance shows no overtime for this person in that month.");
        if (wh.compareTo(quarterHours(mins[0])) > 0 || rh.compareTo(quarterHours(mins[1])) > 0)
            throw HrException.invalid("EXCEEDS_ATTENDANCE", "Attendance shows " + quarterHours(mins[0]).toPlainString() + " hours of working-day overtime and " + quarterHours(mins[1]).toPlainString() + " on holidays and days off. You can approve those or fewer.");
        if (payroll().hasLiveOvertimeRequests(c.org(), empId, m)) throw HrException.conflict("OVERTIME_REQUESTS_EXIST", "This person has per-day overtime requests that still count in that month, so approving the month from attendance would pay the same time twice. Cancel those requests first.");
        String docId = id(c.org(), empId, m);
        HrOvertimeApproval old = mongo.findOne(Query.query(Criteria.where("_id").is(docId)), HrOvertimeApproval.class);
        if (old != null && live(old)) throw HrException.conflict("ALREADY_APPROVED", "Overtime for this person and month is already approved and at least one of those one-offs still counts. Void all of them first to approve again.");
        if (manualOvertime(c.org(), empId, m, old) > 0) throw HrException.conflict("MANUAL_OVERTIME_EXISTS", "Overtime was already entered by hand for this person and month. Void it first, or the hours would be paid twice.");
        List<String> made = new ArrayList<>(); List<Map<String, Object>> views = new ArrayList<>();
        try {
            if (wh.signum() > 0) { Map<String, Object> v = payroll().addApprovedOvertime(c, empId, Map.of("month", m.toString(), "hours", wh.toPlainString(), "multiplier", pol.get("workdayMultiplier"))); made.add(String.valueOf(v.get("id"))); views.add(v); }
            if (rh.signum() > 0) { Map<String, Object> v = payroll().addApprovedOvertime(c, empId, Map.of("month", m.toString(), "hours", rh.toPlainString(), "multiplier", pol.get("restDayMultiplier"))); made.add(String.valueOf(v.get("id"))); views.add(v); }
            HrOvertimeApproval a = new HrOvertimeApproval();
            a.setId(docId); a.setOrganizationId(c.org()); a.setEmployeeId(empId); a.setMonth(m.toString()); a.setAttendanceMinutes(mins[0] + mins[1]);
            a.setWorkdayHours(wh.stripTrailingZeros().toPlainString()); a.setRestDayHours(rh.stripTrailingZeros().toPlainString()); a.setAdjustmentIds(made); a.setApprovedBy(c.email()); a.setApprovedAt(Instant.now());
            if (old != null && mongo.remove(Query.query(Criteria.where("_id").is(docId).and("adjustmentIds").is(old.getAdjustmentIds())), HrOvertimeApproval.class).getDeletedCount() == 0)
                throw new DuplicateKeyException("someone replaced it");   // another approval got there first: this one's one-offs are voided below
            mongo.insert(a);
        } catch (RuntimeException ex) {
            for (String id : made) { try { payroll().voidInternal(c, id); } catch (RuntimeException ignored) { } }
            if (ex instanceof DuplicateKeyException) throw HrException.conflict("ALREADY_APPROVED", "Someone approved this a moment ago. Reload.");
            throw ex;
        }
        return Map.of("adjustments", views);
    }
}
