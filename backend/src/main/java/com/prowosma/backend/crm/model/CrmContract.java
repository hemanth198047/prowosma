package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.annotation.Transient;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_contracts")
public class CrmContract extends CrmBase {
    private String number;
    private String title;
    private String companyId;
    private String dealId;
    private String quoteId;
    private BigDecimal value;
    private String currency;
    private LocalDate startDate;
    private LocalDate endDate;
    private int termMonths;
    private int noticeDays = 60;
    private boolean autoRenew;
    /** ACTIVE | TERMINATED. Whether it is upcoming, due for renewal or expired follows from the dates ({@link #state}). */
    private String status = "ACTIVE";
    private Instant terminatedAt;
    private String terminationReason;
    private String renewalDealId;
    private String notes;
    /** Computed on the way out: UPCOMING | ACTIVE | RENEWAL_DUE | EXPIRED | TERMINATED. Never stored. */
    @Transient private String state;
    @Transient private Long daysLeft;
}
