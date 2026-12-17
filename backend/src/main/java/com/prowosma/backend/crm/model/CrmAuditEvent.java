package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Append-only. Nothing in the CRM updates or deletes these. Passwords, tokens and other secrets are never put in {@code changes}. */
@Data
@Document(collection = "crm_audit")
public class CrmAuditEvent {
    @Id private String id;
    private String organizationId;
    private String actor;
    private Instant at;
    private String action;
    private String objectType;
    private String recordId;
    /** field -> [before, after] */
    private Map<String, Object> changes = new LinkedHashMap<>();
    private String correlationId;
    private String source = "UI";
    private String reason;
}
