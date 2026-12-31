package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A kept answer. Belongs to one workspace and one person (or one background service); the text is stored encrypted. */
@Data
@Document("ai_cache")
public class AiCacheEntry {
    @Id private String id;
    private String organizationId;
    private String actor;
    private String keyHash;
    private String textEnc;
    private int inputTokens;
    private int outputTokens;
    private String provider;
    private String model;
    private Instant createdAt;
    private Instant expiresAt;
    private int hits;
}
