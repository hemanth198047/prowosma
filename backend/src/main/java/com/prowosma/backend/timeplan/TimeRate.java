package com.prowosma.backend.timeplan;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;

/** A person's billing rate (what the client pays) and cost rate (what the person costs), per hour. Id = workspace:email. Visible only to managers. */
@Data
@Document("time_rates")
public class TimeRate {
    @Id private String id;
    private String organizationId;
    private String email;
    private BigDecimal billingRate = BigDecimal.ZERO;
    private BigDecimal costRate = BigDecimal.ZERO;
    private String updatedBy;
}
