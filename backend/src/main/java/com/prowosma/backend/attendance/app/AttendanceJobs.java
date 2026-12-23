package com.prowosma.backend.attendance.app;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Every five minutes: close sessions nobody clocked out of (after the workspace's limit) so a forgotten punch can't run for days. */
@Component
@Slf4j
public class AttendanceJobs {
    private final AttendanceService service;

    @Value("${app.attendance.jobs-enabled:true}")
    private boolean enabled = true;

    private final org.springframework.data.mongodb.core.MongoTemplate mongo;

    public AttendanceJobs(AttendanceService service, org.springframework.data.mongodb.core.MongoTemplate mongo) { this.service = service; this.mongo = mongo; }

    /**
     * One time: people were being clocked out automatically after the workspace's limit, which clients don't want. Every workspace's limit is reset to "never".
     * An administrator who later chooses a limit again keeps it, because the marker stays set.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void resetOldAutoClockOut() {
        try {
            var r = mongo.updateMulti(new org.springframework.data.mongodb.core.query.Query(org.springframework.data.mongodb.core.query.Criteria.where("autoClockOutNever").ne(true)),
                    new org.springframework.data.mongodb.core.query.Update().set("autoClockOutHours", 0).set("autoClockOutNever", true), com.prowosma.backend.attendance.model.AttendanceSettings.class);
            if (r.getModifiedCount() > 0) log.info("attendance: automatic clock-out turned off for {} workspace(s)", r.getModifiedCount());
        } catch (RuntimeException e) {
            log.warn("attendance auto clock-out reset failed: {}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${app.attendance.sweep-ms:300000}", initialDelayString = "${app.attendance.sweep-initial-ms:60000}")
    public void sweep() {
        if (!enabled) return;
        try {
            int n = service.autoClose(Instant.now());
            if (n > 0) log.info("attendance: closed {} forgotten session(s)", n);
        } catch (RuntimeException e) {
            log.warn("attendance sweep failed: {}", e.getClass().getSimpleName());
        }
    }
}
