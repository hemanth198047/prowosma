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
import java.util.Map;

/**
 * A statutory bonus run: the yearly bonus for everybody paid in a period, worked out from their approved payslips with the BONUS_RATE and BONUS_CEILING rules
 * on file, and applied as one voidable bonus earning per person in a chosen later month. One run per period (a voided run frees the period).
 * Nothing is paid here: the earnings reach the normal payslip, approval, posting and bank-file steps of the target month.
 */
@Data
@Document("pay_bonus_runs")
public class PayBonusRun {
    @Id private String id;
    private String organizationId;
    private String fromMonth;
    private String toMonth;
    private String targetMonth;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal percent;
    /** EXCLUDE: someone whose monthly basic is above the wage ceiling gets no bonus. CAP: their wages are counted as if the monthly wage were the ceiling. */
    private String aboveCeiling = "EXCLUDE";
    /** What the employer says the allocable surplus is. Optional; when given the run refuses to exceed it. It is typed in, not worked out. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal allocableSurplus;
    /** APPLIED or VOIDED. */
    /** PAY-025: the signed-off surplus schedule the surplus came from, when it was not typed in. */
    private String surplusScheduleId;
    private String status;
    private String currency;
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total = BigDecimal.ZERO;
    private List<Map<String, Object>> rules = new ArrayList<>();
    /** Set while the run is applied: organizationId:fromMonth:toMonth. Unique, so two runs can't pay the same period; cleared when voided. */
    private String activeKey;
    private String createdBy;
    private Instant createdAt;
    private String voidedBy;
    private Instant voidedAt;

    @Data
    public static class Line {
        private String employeeId;
        private String employeeNumber;
        private String employeeName;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal monthlyWage;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal wageEarned;
        private int daysWorked;
        private int workingDays;
        private boolean eligible;
        private String reason;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
        private String adjustmentId;
    }
}
