package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Money spent on hiring (advertising, agency fees, referral bonuses...), typed in by HR. Exact decimal amounts, one currency per cost. */
@Data
@Document("rec_costs")
public class RecCost {
    @Id private String id;
    private String organizationId;
    /** The job this cost belongs to; null for costs shared by all hiring. */
    private String jobId;
    /** ADVERTISING, AGENCY, REFERRAL, TOOLS, TRAVEL or OTHER. */
    private String category;
    private java.math.BigDecimal amount;
    private String currency;
    private java.time.LocalDate incurredOn;
    private String note;
    private String recordedBy;
    private java.time.Instant createdAt;
}
