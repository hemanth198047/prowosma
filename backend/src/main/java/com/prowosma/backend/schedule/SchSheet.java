package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** One person's timesheet for one week. The id is workspace:person:week-start, so there is one per week. */
@Data
@Document("sch_sheets")
public class SchSheet {
    @Id private String id;
    private String organizationId;
    private String email;
    private String weekStart;
    /** SUBMITTED, APPROVED, REJECTED or LOCKED. A week with no document is still open. */
    private String status;
    private long totalMinutes;
    private long billableMinutes;
    private Map<String, Long> perDay = new LinkedHashMap<>();
    private Instant submittedAt;
    private String decidedBy;
    private String decisionNote;
    private Instant decidedAt;
}
