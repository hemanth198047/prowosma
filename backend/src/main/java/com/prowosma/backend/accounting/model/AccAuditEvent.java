package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Who did what to which accounting record, and when. Append-only. */
@Data
@Document("acc_audit")
public class AccAuditEvent {
    @Id private String id;
    private String organizationId;
    private String actor;
    private String action;
    private String entityType;
    private String entityId;
    private Map<String, Object> detail = new LinkedHashMap<>();
    private Instant at;
}
