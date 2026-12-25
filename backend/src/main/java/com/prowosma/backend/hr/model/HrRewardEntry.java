package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Append-only reward points ledger: positive for points earned or granted, negative for points spent. The balance document is the running total of these. */
@Data
@Document("hr_reward_ledger")
public class HrRewardEntry {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** RECOGNITION, GRANT, REDEMPTION, REFUND */
    private String kind;
    private long points;
    private String reason;
    private String reference;
    private String by;
    private Instant at;
}
