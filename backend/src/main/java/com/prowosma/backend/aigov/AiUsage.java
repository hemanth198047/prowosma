package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One call to the AI model. No prompt or answer text is kept, only counts. */
@Data
@Document("ai_usage")
public class AiUsage {
    @Id private String id;
    private String organizationId;
    private Instant at;
    private String feature;
    /** The signed-in person the call was made for (lower-case email); null for background work. */
    private String userEmail;
    private String provider;
    private String model;
    private int inputTokens;
    private int outputTokens;
    /** user:email for a signed-in person, service:feature for background work. */
    private String actor;
    private boolean cached;
    /** Token counts were estimated from text length because the provider gave none (older assistant path). */
    private boolean estimated;
    private boolean flagged;
    private boolean ok;
    private String failure;
}
