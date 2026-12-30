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
    /** A line of back pay worked out by the arrears tool. Stays out of the base for percentage-of-gross deductions (the arrears tool already worked those out per month) and is approved, rejected and voided together with the other lines of the same set. */
    private boolean arrears;
    /** For arrears: the past month this line is the difference for, and which part (TAXABLE, NONTAXABLE or DEDUCTIONS), so a later revision can start from what was already paid. */
    private String arrearsMonth;
    private String arrearsPart;
    /** A deduction that takes back pay the company overpaid (or notice the person owed): it reduces the salary expense instead of being owed to anybody, so it must not credit deductions payable. */
    private boolean salaryRecovery;
    /** An earning that gives back deductions taken too much earlier: it is cleared against deductions payable, not expensed as salary. */
    private boolean deductionRefund;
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
    /** A second payroll administrator has to confirm voiding an approved one-off: who asked, when and why. */
    private String voidRequestedBy;
    private Instant voidRequestedAt;
    private String voidReason;
    /** The company's share of a benefit catch-up or refund, carried as an employer cost on the payslip (may be negative). Null for ordinary one-offs. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal employerAmount;
    private String voidedBy;
    private Instant voidedAt;
    private String createdBy;
    private Instant createdAt;
}
