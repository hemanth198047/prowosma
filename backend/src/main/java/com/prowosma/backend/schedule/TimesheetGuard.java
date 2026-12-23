package com.prowosma.backend.schedule;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;

/** Stops time being added to or removed from a week whose timesheet has been submitted, approved or locked. */
@Component
public class TimesheetGuard {
    private final MongoTemplate mongo;
    public TimesheetGuard(MongoTemplate mongo) { this.mongo = mongo; }

    public static LocalDate weekStart(LocalDate d) { return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }

    public void requireOpen(String org, String email, LocalDateTime when) {
        if (org == null || email == null || email.isBlank() || when == null) return;
        String id = org + ":" + email.trim().toLowerCase(java.util.Locale.ROOT) + ":" + weekStart(when.toLocalDate());
        SchSheet s = mongo.findOne(Query.query(Criteria.where("_id").is(id)), SchSheet.class);
        if (s != null && !"REJECTED".equals(s.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The timesheet for the week of " + s.getWeekStart() + " is " + s.getStatus().toLowerCase() + ". Ask for it to be reopened to change time in that week.");
    }
}
