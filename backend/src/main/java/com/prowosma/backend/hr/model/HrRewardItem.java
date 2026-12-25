package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Something an employee can spend reward points on. stock null means unlimited. */
@Data
@Document("hr_reward_items")
public class HrRewardItem {
    @Id private String id;
    private String organizationId;
    private String name;
    private String description;
    private long pointsCost;
    private Long stock;
    private boolean active = true;
    private Instant createdAt;
}
