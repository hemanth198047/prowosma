package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.model.HrDepartment;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** Headcount, joiners, leavers and attrition. HR only. Counts people, never pay. */
@Service
public class HrWorkforce {
    private final MongoTemplate mongo;

    public HrWorkforce(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    /** Month by month for the last {@code months} months: people at month end, joiners, leavers, and leavers as a share of the average headcount, by department when asked. */
    public Map<String, Object> analytics(HrContext.Ctx c, int months) {
        c.requireAdmin();
        int n = Math.max(1, Math.min(36, months));
        List<HrEmployee> all = mongo.find(Query.query(org(c.org())), HrEmployee.class);
        Map<String, String> dept = new HashMap<>();
        for (HrDepartment d : mongo.find(Query.query(org(c.org())), HrDepartment.class)) dept.put(d.getId(), d.getName());
        List<Map<String, Object>> rows = new ArrayList<>();
        YearMonth now = YearMonth.now();
        for (int i = n - 1; i >= 0; i--) {
            YearMonth m = now.minusMonths(i);
            String start = m.atDay(1).toString(), end = m.atEndOfMonth().toString(), prevEnd = m.minusMonths(1).atEndOfMonth().toString();
            long open = all.stream().filter(e -> e.getJoinDate().compareTo(prevEnd) <= 0 && (e.getExitDate() == null || e.getExitDate().compareTo(prevEnd) > 0)).count();
            long close = all.stream().filter(e -> e.getJoinDate().compareTo(end) <= 0 && (e.getExitDate() == null || e.getExitDate().compareTo(end) > 0)).count();
            long joined = all.stream().filter(e -> e.getJoinDate().compareTo(start) >= 0 && e.getJoinDate().compareTo(end) <= 0).count();
            long left = all.stream().filter(e -> e.getExitDate() != null && e.getExitDate().compareTo(start) >= 0 && e.getExitDate().compareTo(end) <= 0).count();
            double avg = (open + close) / 2.0;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("month", m.toString()); r.put("openingHeadcount", open); r.put("closingHeadcount", close); r.put("joiners", joined); r.put("leavers", left);
            r.put("attritionPercent", avg == 0 ? null : Math.round(left * 10000.0 / avg) / 100.0);
            rows.add(r);
        }
        Map<String, Long> byDept = new TreeMap<>(), byType = new TreeMap<>();
        for (HrEmployee e : all) if (!"TERMINATED".equals(e.getStatus())) { byDept.merge(e.getDepartmentId() == null ? "No department" : dept.getOrDefault(e.getDepartmentId(), "Unknown"), 1L, Long::sum); byType.merge(e.getEmploymentType(), 1L, Long::sum); }
        Map<String, Long> reasons = new TreeMap<>();
        String since = YearMonth.now().minusMonths(n - 1).atDay(1).toString();
        for (HrEmployee e : all) if (e.getExitDate() != null && e.getExitDate().compareTo(since) >= 0) reasons.merge(e.getExitReason() == null || e.getExitReason().isBlank() ? "No reason given" : e.getExitReason(), 1L, Long::sum);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", LocalDate.now().toString()); out.put("months", rows); out.put("currentByDepartment", byDept); out.put("currentByType", byType); out.put("exitReasons", reasons);
        return out;
    }
}
