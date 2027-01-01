package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One person in one send. The id is random and is the only credential on the open and click links. */
@Data
@Document("crm_email_recipients")
@CompoundIndex(name = "send_record", def = "{'sendId':1,'recordId':1}", unique = true)
@CompoundIndex(name = "org_email_sent", def = "{'organizationId':1,'email':1,'sentAt':-1}")
public class CrmEmailRecipient {
    @Id private String id;
    private String organizationId;
    /** A send id, or "journey:&lt;id&gt;" for a journey step. */
    private String sendId;
    private String channel = "EMAIL";
    private String recordType;
    private String recordId;
    private String name;
    private String email;
    private String phone;
    /** A, B, ... or REST while the A/B test is still running. */
    private String variant;
    private boolean inTest;
    /** QUEUED | SENT | RECORDED | FAILED | SKIPPED */
    private String status = "QUEUED";
    private String error;
    private Instant sentAt, openedAt;
    private int clicks;
    /** HARD | SOFT | COMPLAINT */
    private String bounce;
}
