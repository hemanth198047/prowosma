package com.prowosma.backend.timeplan;

import com.prowosma.backend.schedule.SchHours;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Predicate;

/**
 * One answer to "is this person available on this day?" for booking pages, utilization and capacity planning: working hours, minus days off,
 * company-wide holidays (those with no region or region ALL) and approved leave. A half-day of leave takes half that day's hours from capacity; it does not
 * block booking slots, because the record doesn't say which half. A holiday that belongs to one country isn't applied: a person's country isn't recorded.
 */
public class WorkCalendar {
    private final MongoTemplate mongo;
    public WorkCalendar(MongoTemplate mongo) { this.mongo = mongo; }

    public Predicate<LocalDate> holidays(String org) {
        Set<String> exact = new HashSet<>(), yearly = new HashSet<>();
        Document w = mongo.findOne(Query.query(Criteria.where("_id").is(org)), Document.class, "workspaces");
        if (w != null && w.get("holidays") instanceof List<?> l) for (Object o : l) if (o instanceof Document h) {
            String region = h.getString("region"), d = h.getString("date"); if (d == null || (region != null && !region.isBlank() && !"ALL".equalsIgnoreCase(region))) continue;
            if (d.length() == 5) yearly.add(d); else if (d.length() == 10) { if (Boolean.FALSE.equals(h.get("recurring"))) exact.add(d); else yearly.add(d.substring(5)); }
        }
        return d -> exact.contains(d.toString()) || yearly.contains(d.toString().substring(5));
    }

    /** email (lower case) to date to fraction of the day on approved leave (1 or 0.5). */
    public Map<String, Map<String, double[]>> leave(String org, LocalDate from, LocalDate to) {
        Map<String, Map<String, double[]>> out = new HashMap<>();
        for (Document r : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("kind").is("LEAVE").and("status").is("APPROVED")), Document.class, "attendance_requests")) {
            try {
                LocalDate a = LocalDate.parse(r.getString("fromDate")), b = LocalDate.parse(r.getString("toDate") == null ? r.getString("fromDate") : r.getString("toDate"));
                double frac = Boolean.TRUE.equals(r.get("halfDay")) ? 0.5 : 1;
                for (LocalDate d = a.isBefore(from) ? from : a; !d.isAfter(b) && !d.isAfter(to); d = d.plusDays(1))
                    out.computeIfAbsent(String.valueOf(r.get("email")).toLowerCase(Locale.ROOT), k -> new HashMap<>()).merge(d.toString(), new double[]{frac}, (x, y) -> new double[]{Math.min(1, x[0] + y[0])});
            } catch (RuntimeException skip) { /* an unreadable leave record doesn't stop planning */ }
        }
        return out;
    }

    /** Working minutes between two days (inclusive) after days off, holidays and leave; leaveOut[0] receives the minutes taken away. */
    public static double workingMinutes(SchHours h, Map<String, double[]> myLeave, LocalDate from, LocalDate to, Predicate<LocalDate> holiday, double[] leaveOut) {
        double cap = 0, lost = 0; Set<String> off = new HashSet<>(h.getDaysOff());
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            double day = 0;
            for (SchHours.Window w : h.getWeekly()) if (w.getDay() == d.getDayOfWeek().getValue()) day += Duration.between(LocalTime.parse(w.getStart()), LocalTime.parse(w.getEnd())).toMinutes();
            if (day == 0) continue;
            if (off.contains(d.toString()) || holiday.test(d)) { lost += day; continue; }
            double[] lv = myLeave.get(d.toString()); double frac = lv == null ? 0 : Math.min(1, lv[0]);
            lost += day * frac; cap += day * (1 - frac);
        }
        if (leaveOut != null) leaveOut[0] = lost;
        return cap;
    }

    /** True when the person is away for the whole of that day (day off, company holiday or full-day leave). */
    public static boolean awayAllDay(SchHours h, Map<String, double[]> myLeave, LocalDate d, Predicate<LocalDate> holiday) {
        if (h.getDaysOff().contains(d.toString()) || holiday.test(d)) return true;
        double[] lv = myLeave.get(d.toString()); return lv != null && lv[0] >= 1;
    }
}
