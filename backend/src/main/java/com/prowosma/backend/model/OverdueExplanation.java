package com.prowosma.backend.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * An AI-written sentence about what a late task's recorded facts mean. Kept so it is written once, not on every page load, and written again
 * only when the facts change ({@code factsHash}). Id is {@code organizationId:taskId}.
 */
@Data
@Document(collection = "overdue_explanations")
public class OverdueExplanation {
    @Id private String id;
    private String organizationId;
    private String taskId;
    private String factsHash;
    private String text;
    private Instant generatedAt;
}
