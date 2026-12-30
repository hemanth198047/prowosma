package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A proposed pay version waiting for a second payroll administrator. Applying it adds the normal append-only pay version. */
@Data
@Document("pay_changes")
public class PayChange {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String effectiveMonth;
    /** The pay version as proposed, already validated and normalised. */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128) private java.math.BigDecimal monthlyBasic;
    private java.util.List<PayAssignment.Item> items = new java.util.ArrayList<>();
    private String note;
    /** The pay version in force when it was proposed (null when the person had none). Approval is refused if that has changed. */
    private String baseId;
    /** PENDING, APPLYING (claimed by an approver, resumable), APPLIED, REJECTED or WITHDRAWN. */
    private String status = "PENDING";
    /** SINGLE, IMPORT or PROMOTION. */
    private String source = "SINGLE";
    private String batchId;
    /** The salary grade the basic was checked against, the structure it was copied from (provenance only), and the reason when the basic is outside the grade. */
    private String gradeId;
    private String structureId;
    private String gradeException;
    /** True when the person was taken out of their grade; gradeException then holds the reason. */
    private boolean gradeRemoved;
    private String placementException;
    private String eligibilityException;
    private String retroReason;
    private String proposedBy;
    private Instant proposedAt;
    private String decidedBy;
    private Instant decidedAt;
    private String decisionNote;
}
