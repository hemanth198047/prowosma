package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An approval a rule asked for. Approvers decide in order; the next person is only asked once the one before has approved. One rejection ends it.
 * The actions that came after the approval step in the rule run once, when the last person approves.
 */
@Data
@Document(collection = "crm_approval_requests")
public class CrmApprovalRequest {
    @Id private String id;
    private String organizationId;
    private String ruleId;
    private String ruleName;
    private String title;
    private String recordType;
    private String recordId;
    /** What the record looked like when the approval was asked for (text values only), used when the waiting actions run. */
    @com.fasterxml.jackson.annotation.JsonIgnore private Map<String, Object> facts;
    /** What the record is called, worked out when the list is read; the stored values stay on the server. */
    @org.springframework.data.annotation.Transient private String recordName;
    private List<Step> steps = new ArrayList<>();
    /** Hours each approver has to decide before a reminder goes out (0 or null: no deadline). */
    private Integer deadlineHours;
    /** When the person whose turn it is should have decided (worked out when the list is read). */
    @org.springframework.data.annotation.Transient private Instant dueAt;
    @org.springframework.data.annotation.Transient private boolean overdue;
    /** Who the person whose turn it is has handed their decisions to for now (worked out when the list is read). */
    @org.springframework.data.annotation.Transient private String coveredBy;
    private int currentStep;
    /** PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED */
    private String status;
    /** What happened to the waiting actions once everyone approved. */
    private String outcome;
    private List<CrmAutomationRule.Act> afterApproval = new ArrayList<>();
    private Instant createdAt;
    private Instant decidedAt;
    /** Who the rule ran for. The person who asked can't approve their own request. */
    private String requestedBy;
    /** After this the request can no longer be approved. */
    private Instant expiresAt;
    /** The version of the record when approval was asked for; if it has changed by the time of approval, nothing is approved. */
    @com.fasterxml.jackson.annotation.JsonIgnore private String recordVersion;

    @Data
    public static class Step {
        private String approverEmail;
        /** WAITING | APPROVED | REJECTED */
        private String status;
        private String comment;
        private Instant decidedAt;
        /** Who actually decided: the approver, the person covering for them, or the approver through the e-mailed link. */
        private String decidedBy;
        /** How: SCREEN, COVER or LINK. */
        private String decidedVia;
        /** When this step began to wait for its approver. */
        private Instant askedAt;
        /** Set when the approver didn't answer in time: this person may decide too. */
        private String escalatedTo;
        /** When the reminder went out (once). */
        private Instant remindedAt;
        /** Only a fingerprint of the one-time e-mail link is kept. */
        @com.fasterxml.jackson.annotation.JsonIgnore private String tokenHash;
        @com.fasterxml.jackson.annotation.JsonIgnore private Instant tokenExpiresAt;
    }
}
