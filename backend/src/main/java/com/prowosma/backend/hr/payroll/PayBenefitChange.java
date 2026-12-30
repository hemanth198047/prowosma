package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.model.HrBenefitEnrolment;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A benefit enrolment or end date that reaches back into a month payroll has already approved. It waits for a second administrator; once approved the cover is changed and one visible
 * catch-up (or refund) line per closed month is added to the first month still open. Closed months themselves are never rewritten.
 */
@Data
@Document("pay_benefit_changes")
public class PayBenefitChange {
    @Id private String id;
    private String organizationId;
    /** ENROL, END (cover ended on an earlier date) or CANCEL (cover never should have started). */
    private String kind;
    private String planId;
    private String planName;
    private String employeeId;
    /** ENROL: the start date asked for. END: the new end date. */
    private String date;
    /** END: the enrolment being ended. */
    private String enrolmentId;
    private List<HrBenefitEnrolment.Dependant> dependants = new ArrayList<>();
    private String reason;
    /** SUBMITTING, PENDING_APPROVAL, APPLYING, APPLIED, REJECTED, CANCELLED, STALE. */
    private String status;
    private String approvalId;
    private String requestedBy;
    private String decidedNote;
    private String applyError;
    /** A unique key while the change is live, so two requests for one person and plan can't both be live. */
    @Indexed(unique = true, sparse = true) private String slotKey;
    private String version;
    private List<Item> catchUp = new ArrayList<>();
    private Instant createdAt;
    private Instant appliedAt;

    /** What one closed month would have charged with the change, against what it charged. Employee and employer are signed: negative is a refund. */
    @Data public static class Item {
        private String month;
        private String adjustmentKey;
        private String adjustmentId;
        private String payoutMonth;
        private String basis;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal employeeDelta;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal employerDelta;
        /** What the month really charged the company (payslip lines plus earlier applied changes), and what it should have charged with this change. */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal employerBefore;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal employerAfter;
        /** The change in what counts as income for tax, worked out under the rule in force in the item's own month. */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxableDelta;
    }
}
