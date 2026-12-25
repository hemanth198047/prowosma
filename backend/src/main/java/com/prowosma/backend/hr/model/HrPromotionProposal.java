package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A change of role, department or manager that someone proposes and HR approves. It is applied on its effective date (at once if that is today or earlier) through the normal
 * promotion record. The proposed pay is held here only for payroll administrators to see.
 */
@Data
@Document("hr_promotion_proposals")
public class HrPromotionProposal {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** PROMOTION, TRANSFER or REVISION. */
    private String kind;
    private String effectiveDate;
    private String toDesignationId;
    private String toDepartmentId;
    private String toManagerId;
    private String reason;
    /** PROPOSED, APPROVED (waiting for its date), APPLYING, APPLIED, FAILED, REJECTED or WITHDRAWN. */
    private String status = "PROPOSED";
    private String proposedBy;
    private String proposedByEmployeeId;
    private java.time.Instant createdAt;
    private String decidedBy;
    private String decisionNote;
    private java.time.Instant decidedAt;
    private String payEffectiveMonth;
    /** Set by a payroll administrator at approval; never shown to anyone else. */
    private String newMonthlyBasic;
    private String payNote;
    private String promotionId;
    private String failure;
    private java.time.Instant appliedAt;
}
