package com.prowosma.backend.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/** A rule run that failed part-way and will be tried again. {@code doneActions} actions already succeeded and are not repeated. */
@Data
@Document("automation_retries")
public class AutomationRetry {
    @Id private String id;
    @Indexed private String organizationId;
    private String automationId;
    private String entityType;
    private String entityId;
    private Map<String, Object> context = new HashMap<>();
    private int doneActions;
    private int attempt;            // retries already made
    private String status = "PENDING";   // PENDING | RUNNING
    private LocalDateTime nextAt;
    private String lastError;
    private LocalDateTime createdAt = LocalDateTime.now();
}
