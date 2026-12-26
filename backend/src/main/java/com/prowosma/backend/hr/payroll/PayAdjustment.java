package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A one-off earning (bonus, incentive) or deduction for one person in one month. Never edited: it is voided and a new one is added. */
@Data
@Document("pay_adjustments")
public class PayAdjustment {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String month;
    /** EARNING or DEDUCTION. */
    private String kind;
    private String name;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private String note;
    /** Set on arrears: employee:revisedFrom:targetMonth, so the same arrears can't be applied twice. */
    private String arrearsKey;
    /** True for an expense reimbursement: paid out in full, outside gross for percentage deductions. */
    private boolean reimbursement;
    /** A deduction that clears a loan or advance balance (final settlement): it shows as a loan line and credits the loan account, not deductions payable. */
    private boolean loanRecovery;
    /** For a manual earning: INCENTIVE, BONUS, COMMISSION or OTHER (null counts as OTHER). */
    private String category;
    /** Whether an earning counts toward income tax and the earnings professional tax is worked out on. Stored per one-off. */
    private boolean taxable = true;
    /** Only for reimbursements: true when the claim category was marked taxable. Absent or false (every older row) means the reimbursement stays out of the tax base. Not the same as {@link #taxable}, which defaults to true for one-offs. */
    private Boolean reimbursementTaxable;
    /** Null or APPROVED counts; PENDING and REJECTED never reach a payslip. Only manual one-offs wait for approval, and only when the workspace turns it on. */
    private String status;
    private String decidedBy;
    private Instant decidedAt;
    private String decisionNote;
    private boolean voided;
    private String voidedBy;
    private Instant voidedAt;
    private String createdBy;
    private Instant createdAt;
}
