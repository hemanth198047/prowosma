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

/** One payroll run per workspace and month. Id: org:payroll:YYYY-MM. */
@Data
@Document("pay_runs")
public class PayrollRun {
    @Id private String id;
    private String organizationId;
    private String month;
    /** DRAFT, CALCULATING, CALCULATED, APPROVED or POSTED. */
    private String status = "DRAFT";
    private String currency;
    private long calculatingSince;
    private String calculatedBy;
    private Instant calculatedAt;
    /** Fingerprint of the benefit enrolments and plan costs used when this run was calculated; a different one at approval means the run is stale. */
    private String benefitsStamp;
    /** Summary of the last bank statement checked against this run (the statement itself is not stored). */
    private Instant bankMatchAt;
    private String bankMatchBy;
    private Integer bankMatchedCount;
    private Integer bankNotFoundCount;
    private String approvedBy;
    private Instant approvedAt;
    private int employeeCount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalGross = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalDeductions = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalNet = BigDecimal.ZERO;
    /** Loan recovery in total, principal and interest together. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalLoanRecovery = BigDecimal.ZERO;
    /** The interest inside totalLoanRecovery. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalLoanInterest = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal totalEmployerContrib = BigDecimal.ZERO;
    private String postedBy;
    private Instant postedAt;
    private String entryId;
    private String entryLabel;
    private String postedDate;
    /** Set when a bank file has been generated. Generating a file never releases money: GENERATED_NOT_RELEASED is the only state this system sets. */
    private String bankFileStatus;
    private Instant bankFileAt;
    private String bankFileBy;
    private int bankFileCount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal bankFileTotal;
    private List<Skip> skipped = new ArrayList<>();

    @Data
    public static class Skip { private String employeeId; private String name; private String reason; }
}
