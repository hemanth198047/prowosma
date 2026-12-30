package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A statutory overtime minimum for a jurisdiction and worker category over a date range: the least pay multiplier and the most daily or weekly overtime the law allows.
 * It is data the company enters from an official source (with the address and the date it was checked) and never something the product assumes.
 * Rules are added and ended, never edited, so a request settled last year can still be explained.
 */
@Data
@Document("pay_overtime_rules")
public class PayOvertimeRule {
    @Id private String id;
    private String organizationId;
    private String jurisdiction;
    /** A worker category such as "STANDARD", or "ANY". */
    private String workerCategory;
    private String effectiveFrom;
    private String effectiveTo;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal minWorkdayMultiplier;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal minRestDayMultiplier;
    private Integer dailyCapMinutes;
    private Integer weeklyCapMinutes;
    private String sourceUrl;
    private String verifiedOn;
    private String verifiedBy;
    private String note;
    private String createdBy;
    private Instant createdAt;
}
