package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** One send of a message to a marketing list, with optional A/B test. The template content is copied in when the send starts, so later edits can't change what was sent. */
@Data
@Document("crm_email_sends")
@CompoundIndex(name = "org_status", def = "{'organizationId':1,'status':1}")
public class CrmEmailSend {
    @Id private String id;
    private String organizationId;
    private String name;
    /** EMAIL | SMS | WHATSAPP */
    private String channel = "EMAIL";
    private String listId;
    private String listKind;
    /** DRAFT | TESTING | SENDING | PAUSED | DONE | CANCELLED */
    private String status = "DRAFT";
    private String pausedReason;
    private List<Variant> variants = new ArrayList<>();
    private boolean abTest;
    /** Percent of the list that receives the test variants (the rest waits for the winner), 10 to 50. */
    private int testPercent = 20;
    private int waitHours = 4;
    /** OPEN | CLICK */
    private String metric = "CLICK";
    private String winner;
    private Instant testEndsAt;
    private int queued, sent, failed, skipped, opens, clicks, bounces;
    private String createdBy, startedBy;
    private Instant createdAt, startedAt, finishedAt;

    @Data public static class Variant {
        private String key;
        private String templateId;
        private String subject;
        /** SMS / WhatsApp text. */
        private String body;
        private String preheader;
        /** Copy of the template blocks taken when the send started. */
        private List<Map<String, Object>> blocks = new ArrayList<>();
    }
}
