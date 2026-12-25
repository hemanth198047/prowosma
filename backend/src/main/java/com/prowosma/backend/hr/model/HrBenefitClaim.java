package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;

/** A claim an employee makes under an insurance plan. This tracks its progress; money is settled by the insurer, not here. */
@Data
@Document("hr_benefit_claims")
public class HrBenefitClaim {
    @Id private String id;
    private String organizationId;
    private String enrolmentId;
    private String planId;
    private String employeeId;
    /** The employee or the named dependant the claim is for. */
    private String claimant;
    private BigDecimal amount;
    private String incidentDate;
    private String description;
    /** SUBMITTED, WITH_INSURER, APPROVED, REJECTED, SETTLED */
    private String status = "SUBMITTED";
    private BigDecimal approvedAmount;
    private String note;
    private String decidedBy;
    private Instant createdAt;
    private Instant updatedAt;
}
