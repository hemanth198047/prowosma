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

    public HrAttendanceLopService(MongoTemplate mongo, HrAttendanceService att) { this.mongo = mongo; this.att = att; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static YearMonth month(String ym) {
        try { return YearMonth.parse(ym); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); }
    }

    private boolean locked(String org, YearMonth ym) {
        return mongo.exists(Query.query(org(org).and("status").in("APPROVED", "POSTED").and("month").gte(ym.toString())), PayrollRun.class);
    }

    /** Per person with a shift: what attendance suggests, and what HR has confirmed so far. HR administrators only. */
    public Map<String, Object> proposal(HrContext.Ctx c, String ym) {
        c.requireAdmin();
        YearMonth m = month(ym);
        Set<String> withShift = new HashSet<>();
        for (HrShiftAssignment a : mongo.find(Query.query(org(c.org()).and("effectiveFrom").lte(m.atEndOfMonth().toString())), HrShiftAssignment.class)) withShift.add(a.getEmployeeId());
        Map<String, HrAttendanceLop> confirmed = new HashMap<>();
        for (HrAttendanceLop l : mongo.find(Query.query(org(c.org()).and("month").is(m.toString())), HrAttendanceLop.class)) confirmed.put(l.getEmployeeId(), l);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("joinDate").lte(m.atEndOfMonth().toString())).with(Sort.by("lastName")).limit(1000), HrEmployee.class)) {
            if (!withShift.contains(e.getId())) continue;
            if (e.getExitDate() != null && e.getExitDate().compareTo(m.atDay(1).toString()) < 0) continue;
            @SuppressWarnings("unchecked") Map<String, Object> sum = (Map<String, Object>) att.month(c, e.getId(), m.toString()).get("summary");
            long absent = ((Number) sum.get("absentDays")).longValue(), half = ((Number) sum.get("halfDays")).longValue(), shortDays = ((Number) sum.get("shortDays")).longValue();
            BigDecimal suggested = BigDecimal.valueOf(absent + shortDays).add(BigDecimal.valueOf(half).multiply(new BigDecimal("0.5")));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeId", e.getId()); r.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
            r.put("absentDays", absent); r.put("halfDays", half); r.put("shortDays", shortDays); r.put("suggestedDays", suggested.toPlainString());
            HrAttendanceLop l = confirmed.get(e.getId());
            r.put("confirmedDays", l == null ? null : l.getDays().toPlainString()); r.put("reason", l == null ? null : l.getReason());
            if (suggested.signum() > 0 || l != null) rows.add(r);
        }
        return Map.of("month", m.toString(), "locked", locked(c.org(), m), "rows", rows);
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
        if (locked(c.org(), m)) throw HrException.conflict("PAYROLL_APPROVED", "Payroll for " + m + " or a later month is approved, so unpaid days can't change.");
        String id = c.org() + ":" + e.getId() + ":" + m;
        if (days.signum() == 0) { mongo.remove(Query.query(Criteria.where("_id").is(id)), HrAttendanceLop.class); return Map.of("employeeId", e.getId(), "month", m.toString(), "days", "0"); }
        HrAttendanceLop l = new HrAttendanceLop();
        l.setId(id); l.setOrganizationId(c.org()); l.setEmployeeId(e.getId()); l.setMonth(m.toString()); l.setDays(days.stripTrailingZeros().scale() < 0 ? days.setScale(0) : days); l.setReason(reason); l.setConfirmedBy(c.email()); l.setConfirmedAt(Instant.now());
        mongo.save(l);
        return Map.of("employeeId", e.getId(), "month", m.toString(), "days", l.getDays().toPlainString());
    }
}
