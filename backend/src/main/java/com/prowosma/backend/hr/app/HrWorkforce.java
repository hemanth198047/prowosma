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
        out.putAll(breakdowns(all, dept, since));
        out.put("asOf", LocalDate.now().toString()); out.put("months", rows); out.put("currentByDepartment", byDept); out.put("currentByType", byType); out.put("exitReasons", reasons);
        return out;
    }

    // ------------------------------------------------------------------ cohort, tenure and manager views

    private static final String[] BANDS = {"Under 1 year", "1 to 2 years", "2 to 5 years", "5 years or more"};

    private static String band(long months) { return months < 12 ? BANDS[0] : months < 24 ? BANDS[1] : months < 60 ? BANDS[2] : BANDS[3]; }

    private static long monthsBetween(String from, String to) {
        try { return java.time.temporal.ChronoUnit.MONTHS.between(LocalDate.parse(from), LocalDate.parse(to)); } catch (RuntimeException e) { return 0; }
    }

    /**
     * Attrition by department, tenure at exit and manager; join-year cohorts; early attrition. All over the same window as the monthly table.
     * Department is the one on the record now. Manager is who the person reported to when they left (recorded from this release on; earlier leavers have none and are left out of the manager view).
     * Attrition % = leavers in the window divided by the average of headcount at the start and at the end of the window.
     */
    private Map<String, Object> breakdowns(List<HrEmployee> all, Map<String, String> dept, String since) {
        String today = LocalDate.now().toString();
        Map<String, String> person = new HashMap<>();
        for (HrEmployee e : all) person.put(e.getId(), (e.getFirstName() + " " + e.getLastName()).trim());
        List<HrEmployee> leavers = all.stream().filter(e -> e.getExitDate() != null && e.getExitDate().compareTo(since) >= 0 && e.getExitDate().compareTo(today) <= 0).toList();
        String startRef = LocalDate.parse(since).minusDays(1).toString();
        java.util.function.Predicate<HrEmployee> atStart = e -> e.getJoinDate().compareTo(startRef) <= 0 && (e.getExitDate() == null || e.getExitDate().compareTo(startRef) > 0);
        java.util.function.Predicate<HrEmployee> atEnd = e -> e.getJoinDate().compareTo(today) <= 0 && (e.getExitDate() == null || e.getExitDate().compareTo(today) > 0);

        Map<String, Object> out = new LinkedHashMap<>();
        // by department
        Map<String, long[]> d = new TreeMap<>();   // [start, end, leavers]
        for (HrEmployee e : all) {
            String k = e.getDepartmentId() == null ? "No department" : dept.getOrDefault(e.getDepartmentId(), "Unknown");
            long[] v = d.computeIfAbsent(k, x -> new long[3]);
            if (atStart.test(e)) v[0]++; if (atEnd.test(e)) v[1]++;
        }
        for (HrEmployee e : leavers) d.computeIfAbsent(e.getDepartmentId() == null ? "No department" : dept.getOrDefault(e.getDepartmentId(), "Unknown"), x -> new long[3])[2]++;
        List<Map<String, Object>> byDept = new ArrayList<>();
        d.forEach((k, v) -> { if (v[0] + v[1] + v[2] > 0) byDept.add(rate(k, v[0], v[1], v[2])); });
        out.put("attritionByDepartment", byDept);

        // by manager (current manager of the leaver)
        Map<String, long[]> m = new TreeMap<>();
        for (HrEmployee e : all) { String boss = e.getManagerId() != null ? e.getManagerId() : e.getExitManagerId(); if (boss != null) { long[] v = m.computeIfAbsent(boss, x -> new long[3]); if (atStart.test(e)) v[0]++; if (atEnd.test(e)) v[1]++; } }
        for (HrEmployee e : leavers) if (e.getExitManagerId() != null) m.computeIfAbsent(e.getExitManagerId(), x -> new long[3])[2]++;
        List<Map<String, Object>> byMgr = new ArrayList<>();
        m.forEach((k, v) -> { if (v[2] > 0) { Map<String, Object> r = rate(person.getOrDefault(k, "Unknown"), v[0], v[1], v[2]); r.put("managerId", k); byMgr.add(r); } });
        byMgr.sort((x, y) -> Long.compare((long) y.get("leavers"), (long) x.get("leavers")));
        out.put("attritionByManager", byMgr);

        // tenure at exit and tenure of people now
        Map<String, Long> exitTenure = new LinkedHashMap<>(), nowTenure = new LinkedHashMap<>();
        for (String b : BANDS) { exitTenure.put(b, 0L); nowTenure.put(b, 0L); }
        for (HrEmployee e : leavers) exitTenure.merge(band(monthsBetween(e.getJoinDate(), e.getExitDate())), 1L, Long::sum);
        for (HrEmployee e : all) if (atEnd.test(e)) nowTenure.merge(band(monthsBetween(e.getJoinDate(), today)), 1L, Long::sum);
        out.put("leaversByTenure", exitTenure); out.put("currentByTenure", nowTenure);
        long early = leavers.stream().filter(e -> monthsBetween(e.getJoinDate(), e.getExitDate()) < 12).count();
        out.put("earlyLeavers", early);
        out.put("earlyAttritionPercent", leavers.isEmpty() ? null : Math.round(early * 10000.0 / leavers.size()) / 100.0);
        OptionalDouble avg = leavers.stream().mapToLong(e -> monthsBetween(e.getJoinDate(), e.getExitDate())).average();
        out.put("averageTenureAtExitMonths", avg.isPresent() ? Math.round(avg.getAsDouble() * 10) / 10.0 : null);

        // join-year cohorts: how many were hired in the year and how many are still here
        Map<Integer, long[]> c = new TreeMap<>();
        for (HrEmployee e : all) {
            int y;
            try { y = LocalDate.parse(e.getJoinDate()).getYear(); } catch (RuntimeException x) { continue; }
            long[] v = c.computeIfAbsent(y, k -> new long[2]);
            v[0]++; if (e.getExitDate() == null || e.getExitDate().compareTo(today) > 0) v[1]++;
        }
        List<Map<String, Object>> cohorts = new ArrayList<>();
        c.forEach((y, v) -> cohorts.add(Map.of("year", y, "hired", v[0], "stillHere", v[1], "retentionPercent", Math.round(v[1] * 10000.0 / v[0]) / 100.0)));
        out.put("cohorts", cohorts);
        return out;
    }

    private static Map<String, Object> rate(String name, long start, long end, long leavers) {
        double avg = (start + end) / 2.0;
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("name", name); r.put("startHeadcount", start); r.put("endHeadcount", end); r.put("leavers", leavers);
        r.put("attritionPercent", avg == 0 ? null : Math.round(leavers * 10000.0 / avg) / 100.0);
        return r;
    }
}
