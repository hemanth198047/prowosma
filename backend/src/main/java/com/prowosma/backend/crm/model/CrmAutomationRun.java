package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One time a rule ran (or was tried). Append-only; shown to admins so an automation is never a black box. */
@Data
@Document(collection = "crm_automation_runs")
public class CrmAutomationRun {
    @Id private String id;
    private String organizationId;
    private String ruleId;
    private String ruleName;
    private String event;
    private String recordType;
    private String recordId;
    private String actor;
    /** DONE | PARTIAL | FAILED */
    private String status;
    private String message;
    private Instant at;
}
