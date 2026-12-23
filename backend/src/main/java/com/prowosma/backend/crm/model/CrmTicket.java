package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.annotation.Transient;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** {@code ownerEmail} is the assigned agent. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_tickets")
public class CrmTicket extends CrmBase {
    private String number;
    private String subject;
    private String description;
    private String companyId;
    private String contactId;
    private String dealId;
    /** LOW | MEDIUM | HIGH | URGENT */
    private String priority = "MEDIUM";
    /** OPEN | IN_PROGRESS | WAITING_CUSTOMER | RESOLVED | CLOSED */
    private String status = "OPEN";
    private String channel = "MANUAL";
    private String category;
    private String resolution;
    private List<Comment> comments = new ArrayList<>();
    private Instant firstResponseAt;
    private Instant resolvedAt;
    private Instant waitingSince;
    private long pausedSeconds;
    private Instant responseDueAt;
    private Instant resolutionDueAt;
    /** The ticket this one was split from. A parent can't be resolved while a child is still open. */
    private String parentId;
    private String groupId;
    /** 0 none, 1 flagged to the team, 2 passed to the escalation contact. */
    private int escalationLevel;
    private Instant escalatedAt;
    /** Customer satisfaction, from the customer's own link. */
    private Integer csatScore;
    private Integer npsScore;
    private String csatComment;
    private Instant csatAt;
    @com.fasterxml.jackson.annotation.JsonIgnore private String csatTokenHash;
    @com.fasterxml.jackson.annotation.JsonIgnore private Instant csatExpiresAt;
    @Transient private String responseState;
    @Transient private String resolutionState;

    @Data
    public static class Comment {
        private String id;
        private String author;
        private String body;
        /** Internal notes are never shown to the customer. */
        private boolean internal;
        private Instant at;
    }
}
