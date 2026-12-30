package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Puts people in a salary grade (and optionally a structure) by designation and/or department. More specific rules win, then higher priority; two equally good matches are not guessed between. */
@Data
@Document("pay_placement_rules")
public class PayPlacementRule {
    @Id private String id;
    private String organizationId;
    private String name;
    private String designationId;
    private String departmentId;
    private String gradeId;
    private String structureId;
    private int priority;
    /** The rule applies to pay versions effective from this month on. Never in the past when created. */
    private String effectiveFrom;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
}
