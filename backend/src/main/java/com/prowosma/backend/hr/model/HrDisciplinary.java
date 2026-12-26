package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A disciplinary record. Written by HR as a draft nobody else sees; once issued the employee can see it, acknowledge receiving it (not agreeing with it) or appeal.
 * Managers never see these. An issued record is never edited or deleted: it can only be withdrawn with a written reason.
 */
@Data
@Document("hr_disciplinary")
public class HrDisciplinary {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** VERBAL_WARNING, WRITTEN_WARNING, FINAL_WARNING, SUSPENSION or OTHER. */
    private String type;
    private String incidentDate;
    private String summary;
    /** What was decided (for example "written warning, valid for 12 months"). */
    private String action;
    /** Optional date after which the warning no longer counts. */
    private String validUntil;
    /** For a suspension: the days the person was suspended. Not the same as how long the record counts. */
    private String suspendedFrom;
    private String suspendedTo;
    /** DRAFT, ISSUED, ACKNOWLEDGED, APPEALED, UPHELD or WITHDRAWN. */
    private String status = "DRAFT";
    private String createdBy;
    private Instant createdAt;
    private String issuedBy;
    private Instant issuedAt;
    private Instant acknowledgedAt;
    private String appealStatement;
    private Instant appealedAt;
    private String decisionBy;
    private String decisionReason;
    private Instant decidedAt;
    private List<String> trail = new ArrayList<>();
}
