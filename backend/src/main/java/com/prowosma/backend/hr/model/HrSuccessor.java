package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One person named as a possible successor for one designation (role). HR-only: it is confidential and never shown to the person named. */
@Data
@Document("hr_successors")
public class HrSuccessor {
    @Id private String id;
    private String organizationId;
    private String designationId;
    private String employeeId;
    /** READY_NOW | WITHIN_1_YEAR | WITHIN_2_YEARS | LATER */
    private String readiness;
    private String notes;
    private String addedBy;
    private Instant addedAt;
}
