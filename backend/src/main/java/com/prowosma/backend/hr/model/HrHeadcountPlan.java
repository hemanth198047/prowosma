package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_headcount_plans")
public class HrHeadcountPlan {
    @Id private String id;
    private String organizationId;
    private String departmentId;
    private int year;
    private int plannedHeads;
    private String note;
    /** Optional yearly people-cost budget for the department, in budgetCurrency. */
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128) private java.math.BigDecimal annualBudget;
    private String budgetCurrency;
    private String updatedBy;
    private java.time.Instant updatedAt;
}
