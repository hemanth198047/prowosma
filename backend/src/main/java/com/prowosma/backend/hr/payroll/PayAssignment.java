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

/** One version of an employee's pay. Append-only: a raise is a new version effective from a later month. Id: org:employee:YYYY-MM. */
@Data
@Document("pay_assignments")
public class PayAssignment {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** First day of the month it takes effect, e.g. 2027-04-01. */
    private String effectiveFrom;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal monthlyBasic;
    private List<Item> items = new ArrayList<>();
    private String note;
    /** Who applied it (the approver when approval is on). */
    private String createdBy;
    /** The person who proposed it, and the pay change or import batch it came from; both null for a version saved directly. */
    private String proposedBy;
    private String changeId;
    /** The salary grade the basic was checked against, the structure it was copied from (provenance only), and the reason when the basic is outside the grade. */
    private String gradeId;
    private String structureId;
    private String gradeException;
    /** True when the person was taken out of their grade; gradeException then holds the reason. */
    private boolean gradeRemoved;
    /** The placement rule that chose the grade, and the reason when a person was placed differently from the rule that matched. */
    private String placementRuleId;
    private String placementException;
    /** The reason when a component was given to someone whose grade isn't eligible for it. */
    private String eligibilityException;
    /** Why this pay version is dated before the month it was entered in; it is approved like any exception. */
    private String retroReason;
    private Instant createdAt;

    @Data
    public static class Item {
        private String componentId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    }
}
