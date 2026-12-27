package com.prowosma.backend.bi;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A person's own scheduled copy of the business overview, e-mailed to them only, built with their own access. The id is workspace:email. */
@Data
@Document("bi_subscriptions")
public class BiSubscription {
    @Id private String id;
    private String organizationId;
    private String email;
    /** DAILY, WEEKLY or MONTHLY. */
    private String frequency;
    private Instant lastSentAt;
}
