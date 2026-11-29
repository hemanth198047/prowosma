package com.prowosma.backend.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One thank-you from a teammate. Part of Spotlight (peer recognition). */
@Data
@Document(collection = "kudos")
@CompoundIndex(name = "org_created", def = "{'organizationId': 1, 'createdAt': -1}")
public class Kudos {
    @Id
    private String id;
    private String organizationId;
    private String fromEmail;
    private String fromName;
    private String toEmail;
    private String toName;
    private String value;          // SHIPPED | HELPED | HARD_PROBLEM | COLLAB | ABOVE_BEYOND
    private String message;
    private String taskId;         // optional link, not validated: it is only a pointer
    private String projectId;
    private LocalDateTime createdAt = LocalDateTime.now();
    /** emoji -> emails of people who reacted */
    private Map<String, List<String>> reactions = new LinkedHashMap<>();
}
