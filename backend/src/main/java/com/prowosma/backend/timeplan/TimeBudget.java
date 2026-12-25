package com.prowosma.backend.timeplan;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;

/** Hours and money set aside for a project. Id = workspace:projectId. */
@Data
@Document("time_budgets")
public class TimeBudget {
    @Id private String id;
    private String organizationId;
    private String projectId;
    private int budgetMinutes;
    private BigDecimal budgetAmount = BigDecimal.ZERO;
    /** Warn when this percent of the hours or the amount is used. */
    private int alertPercent = 80;
    private String updatedBy;
}
