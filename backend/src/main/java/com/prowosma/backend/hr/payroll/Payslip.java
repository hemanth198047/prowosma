package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One employee's pay for one month. Written by a calculation, replaced by a recalculation, never edited after approval. Id: org:YYYY-MM:employee on the default calendar, org:code:periodStart:employee on any other. daysInMonth is the number of days in the pay period. */
@Data
@Document("pay_slips")
public class Payslip {
    @Id private String id;
    private String organizationId;
    private String runId;
    private String month;
    private String calendarId;
    private String periodStart;
    private String periodEnd;
    private String employeeId;
    private String employeeNumber;
    private String employeeName;
    /** The person's department when this payslip was worked out (null on older payslips). */
    private String departmentId;
    private int daysInMonth;
    private int employedDays;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal lopDays = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal payableDays = BigDecimal.ZERO;
    private String assignmentId;
    private List<Line> lines = new ArrayList<>();
    /** Employer contributions (not deducted from the employee). */
    private List<Line> employerLines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal employerTotal = BigDecimal.ZERO;
    /** Employer-paid benefit value counted as income for tax this month (PAY-012), and the part of it that repeats every month. Never negative. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxableBenefit = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxableBenefitRecurring = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal statutoryWage;
    /** Gross that counts for income tax (taxable earnings, no reimbursements) and the tax deducted on this payslip: what later months project from. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxableGross;
    /** PAY-017: verified declarations that reduced the projected taxable income for this month's tax, under accepted rules only. Null when none applied. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal declarationDeduction;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal tdsAmount;
    /** The rules this payslip used, frozen at calculation time. */
    private List<RuleUse> rulesUsed = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal gross = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalDeductions = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal net = BigDecimal.ZERO;

    @Data
    public static class RuleUse {
        private String ruleId; private String kind; private String jurisdiction; private String effectiveFrom; private String sourceUrl; private String verifiedOn; private String verifiedBy;
        private java.util.Map<String, String> parameters;
        private String note;
    }
    @Data
    public static class Line {
        private String componentId;
        private String name;
        private String kind;
        /** LOAN for a loan or advance recovery; otherwise null. */
        private String source;
        /** How the amount was worked out, in words, e.g. "40% of basic 3,000.00". */
        private String basis;
        /** Only set on one-off earnings: false when the earning does not count for income tax. */
        private Boolean taxable;
        /** True on an earning made from approved overtime (set when the slip is built; slips from before this change are read by name). */
        private Boolean overtime;
        /** True on a termination payment that the Code on Wages leaves outside the wage definition altogether (gratuity on termination, section 2(y)(j)); it does not count in the 50% add-back test. */
        private Boolean terminal;
        /** On a loan recovery line: how much of the amount is interest (the rest is principal). */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal interest;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
        /** On a benefit line: the plan, and the full monthly cost it was worked from, so a later back-dated change can be set against what was really charged. Old lines have neither. */
        private String planId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitCost;
    }
}
