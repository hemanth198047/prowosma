package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document("hr_reward_redemptions")
public class HrRewardRedemption {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String itemId;
    private String itemName;
    private long pointsSpent;
    /** PENDING, FULFILLED or REJECTED (points are given back). */
    private String status = "PENDING";
    private String note;
    private String decidedBy;
    private Instant createdAt;
    private Instant decidedAt;
}
