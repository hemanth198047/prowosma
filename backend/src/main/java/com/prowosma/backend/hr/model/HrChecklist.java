package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A started checklist for one employee. Its tasks are separate documents so each can be completed with an atomic conditional update. Id: org:employee:template. */
@Data
@Document("hr_checklists")
public class HrChecklist {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String templateId;
    private String name;
    private String kind;
    private String startDate;
    private boolean cancelled;
    private String createdBy;
    private Instant createdAt;
}
