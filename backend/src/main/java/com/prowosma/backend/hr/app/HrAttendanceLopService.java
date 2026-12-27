package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrAttendanceLop;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrShiftAssignment;
import com.prowosma.backend.hr.payroll.PayrollRun;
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
 * Hands attendance to payroll. HR reviews a month: the proposal counts a day with no check-in, no leave and no holiday as one absent day, a short day as
 * absent and a half day as half. HR confirms the unpaid days per person, with a reason; payroll adds the confirmed days to unpaid leave when it calculates
 * that month. Nothing flows to payroll without that confirmation, and a month whose payroll is already approved can't be changed.
 */
@Service
public class HrAttendanceLopService {
    private final MongoTemplate mongo;
    private final HrAttendanceService att;
    private final HrLeave leave;

    private final com.prowosma.backend.hr.payroll.PayCalendars calendars;

    public HrAttendanceLopService(MongoTemplate mongo, HrAttendanceService att, HrLeave leave, com.prowosma.backend.hr.payroll.PayCalendars calendars) { this.mongo = mongo; this.att = att; this.leave = leave; this.calendars = calendars; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static YearMonth month(String ym) {
        try { return YearMonth.parse(ym); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); }
    }

    private boolean locked(String org, YearMonth ym) {
        return mongo.exists(Query.query(org(org).and("status").in("APPROVED", "POSTED").and("month").gte(ym.toString())), PayrollRun.class);
    }

    static final int MAX_PEOPLE = 1000;

    private BigDecimal unpaidLeave(String org, HrEmployee e, YearMonth m) {
        return leave.unpaidLeaveDays(org, e.getId(), m.atDay(1), m.atEndOfMonth());
    }

    /** Confirmations for a month whose suggestion has since changed (leave approved, a correction made). Payroll won't approve while any exist, because the confirmed days could double up with leave. */
    public List<String> staleConfirmations(String org, YearMonth m) {
        List<HrAttendanceLop> docs = mongo.find(Query.query(org(org).and("month").is(m.toString())), HrAttendanceLop.class);
        if (docs.isEmpty()) return List.of();
        List<String> ids = new ArrayList<>(); for (HrAttendanceLop l : docs) ids.add(l.getEmployeeId());
        HrAttendanceService.Bulk bulk = att.new Bulk(org, m, ids);
        Map<String, HrEmployee> emps = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(org).and("_id").in(ids)), HrEmployee.class)) emps.put(e.getId(), e);
        List<String> out = new ArrayList<>();
        for (HrAttendanceLop l : docs) {
            HrEmployee e = emps.get(l.getEmployeeId());
            if (e == null || l.getSuggestedWhenConfirmed() == null) continue;
            boolean changed = l.getSuggestedWhenConfirmed().compareTo(suggested(e, m, bulk)) != 0;
            // someone with no shift has no suggestion to change, so unpaid leave approved afterwards is compared directly
            if (!changed && !bulk.assignments.containsKey(e.getId()) && l.getUnpaidLeaveWhenConfirmed() != null && l.getUnpaidLeaveWhenConfirmed().compareTo(unpaidLeave(org, e, m)) != 0) changed = true;
            if (changed) out.add(l.getEmployeeId());
        }
        return out;
    }

    /** What attendance suggests for one person and month, from data loaded once for the whole workspace. */
    private BigDecimal suggested(HrEmployee e, YearMonth m, HrAttendanceService.Bulk bulk) {
        @SuppressWarnings("unchecked") Map<String, Object> sum = (Map<String, Object>) att.computeMonth(e, m, bulk).get("summary");
        return new BigDecimal(String.valueOf(sum.get("suggestedUnpaidDays")));
    }

    /** Per person with a shift: what attendance suggests, and what HR has confirmed so far. HR administrators only. */
    public Map<String, Object> proposal(HrContext.Ctx c, String ym) {
        c.requireAdmin();
        YearMonth m = month(ym);
        Set<String> withShift = new HashSet<>();
        for (HrShiftAssignment a : mongo.find(Query.query(org(c.org()).and("effectiveFrom").lte(m.atEndOfMonth().toString())), HrShiftAssignment.class)) withShift.add(a.getEmployeeId());
        // issued suspensions whose suspended days overlap the month are shown to HR beside the person; nothing is deducted for them automatically
        Map<String, List<String>> suspensions = new HashMap<>();
        for (com.prowosma.backend.hr.model.HrDisciplinary d : mongo.find(Query.query(org(c.org()).and("type").is("SUSPENSION").and("status").in("ISSUED", "ACKNOWLEDGED", "UPHELD").and("suspendedFrom").lte(m.atEndOfMonth().toString()).and("suspendedTo").gte(m.atDay(1).toString())), com.prowosma.backend.hr.model.HrDisciplinary.class)) {
            if (d.getEmployeeId().equals(c.employeeId())) continue;
            suspensions.computeIfAbsent(d.getEmployeeId(), k -> new ArrayList<>()).add(d.getSuspendedFrom() + " to " + d.getSuspendedTo());
        }
        withShift.addAll(suspensions.keySet());
        Query q = Query.query(org(c.org()).and("joinDate").lte(m.atEndOfMonth().toString()).and("_id").in(withShift)).with(Sort.by("lastName"));
        long total = mongo.count(q, HrEmployee.class);
        List<HrEmployee> people = new ArrayList<>();
        for (HrEmployee e : mongo.find(q.limit(MAX_PEOPLE), HrEmployee.class)) if (e.getExitDate() == null || e.getExitDate().compareTo(m.atDay(1).toString()) >= 0) people.add(e);
        List<String> ids = new ArrayList<>(); for (HrEmployee e : people) ids.add(e.getId());
        HrAttendanceService.Bulk bulk = att.new Bulk(c.org(), m, ids);
        Map<String, HrAttendanceLop> confirmed = new HashMap<>();
        for (HrAttendanceLop l : mongo.find(Query.query(org(c.org()).and("month").is(m.toString())), HrAttendanceLop.class)) confirmed.put(l.getEmployeeId(), l);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HrEmployee e : people) {
            @SuppressWarnings("unchecked") Map<String, Object> sum = (Map<String, Object>) att.computeMonth(e, m, bulk).get("summary");
            BigDecimal sug = new BigDecimal(String.valueOf(sum.get("suggestedUnpaidDays")));
            HrAttendanceLop l = confirmed.get(e.getId());
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeId", e.getId()); r.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
            r.put("absentDays", sum.get("absentDays")); r.put("halfDays", sum.get("halfDays")); r.put("shortDays", sum.get("shortDays")); r.put("suggestedDays", sug.toPlainString());
            r.put("confirmedDays", l == null ? null : l.getDays().toPlainString()); r.put("reason", l == null ? null : l.getReason());
            r.put("changedSinceConfirmed", l != null && l.getSuggestedWhenConfirmed() != null && l.getSuggestedWhenConfirmed().compareTo(sug) != 0);
            r.put("suspensions", suspensions.getOrDefault(e.getId(), List.of()));
            if (sug.signum() > 0 || l != null || suspensions.containsKey(e.getId())) rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", m.toString()); out.put("locked", locked(c.org(), m)); out.put("rows", rows); out.put("truncated", total > MAX_PEOPLE);
        return out;
    }

    /** HR confirms (or changes) the unpaid days for one person and month. Zero removes the confirmation. */
    public Map<String, Object> confirm(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        YearMonth m = month(String.valueOf(b.get("month")));
        HrEmployee e = b.get("employeeId") == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("employeeId")))), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if (e.getId().equals(c.employeeId()) || c.email().equalsIgnoreCase(e.getWorkEmail())) throw HrException.forbidden("You can't confirm unpaid days for yourself.");
        BigDecimal days;
        try { days = new BigDecimal(String.valueOf(b.get("days")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DAYS", "Enter the number of unpaid days."); }
        if (days.signum() < 0 || days.compareTo(BigDecimal.valueOf(m.lengthOfMonth())) > 0 || days.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() > 0) throw HrException.invalid("INVALID_DAYS", "Unpaid days are in steps of half a day, from 0 to the days in the month.");
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (days.signum() > 0 && (reason.isEmpty() || reason.length() > 300)) throw HrException.invalid("INVALID_REASON", "Say why, in at most 300 characters.");
        if (days.signum() > 0 && calendars.onNonMonthlyCalendar(c.org(), e.getId(), m.atDay(1), m.atEndOfMonth())) throw HrException.conflict("UNPAID_DAYS_PERIOD", "This person is paid weekly or fortnightly, and unpaid days from attendance are a count for the whole month that can't be taken off one period. Record the absence as unpaid leave (which is by date), or pay them monthly.");
        if (calendars.monthOrLaterClosed(c.org(), e.getId(), m, true)) throw HrException.conflict("PAYROLL_APPROVED", "Payroll for " + m + " or a later month is approved, so unpaid days can't change.");
        String id = c.org() + ":" + e.getId() + ":" + m;
        // a zero is kept (not deleted) so payroll can tell that a calculated run predates the change
        HrAttendanceLop l = new HrAttendanceLop();
        l.setSuggestedWhenConfirmed(suggested(e, m, att.new Bulk(c.org(), m, List.of(e.getId()))));
        l.setUnpaidLeaveWhenConfirmed(unpaidLeave(c.org(), e, m));
        l.setId(id); l.setOrganizationId(c.org()); l.setEmployeeId(e.getId()); l.setMonth(m.toString()); l.setDays(days.stripTrailingZeros().scale() < 0 ? days.setScale(0) : days); l.setReason(reason.isEmpty() ? null : reason); l.setConfirmedBy(c.email()); l.setConfirmedAt(Instant.now());
        mongo.save(l);
        return Map.of("employeeId", e.getId(), "month", m.toString(), "days", l.getDays().toPlainString());
    }
}
