package com.prowosma.backend.approvals;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One request for human approval, from any module. The module supplies a short summary (only what a person needs to decide), the version of the
 * thing being approved, and the people who decide, in stages: stages run one after another; inside a stage the approvers decide in parallel and
 * either all of them must approve (ALL) or the first yes is enough (ANY). Any rejection ends the request.
 */
@Data
@Document(collection = "ap_cases")
public class ApprovalCase {
    @Id private String id;
    private String organizationId;
    /** Which module asked, e.g. AI_ACTION. The module's handler is called when the request is decided. */
    private String module;
    private String type;
    /** The module's own id for what is being approved. */
    private String sourceId;
    /** What the thing looked like when approval was asked for. If it has changed by the time someone decides, nothing is approved. */
    private String version;
    private String title;
    /** The minimum a person needs to decide: label/value pairs written by the module. Nothing else about the record is shown to an approver. */
    private List<Map<String, String>> summary = new ArrayList<>();
    private String requestedBy;
    private boolean proposedByAi;
    private boolean selfApprovalAllowed;
    /** PENDING | NEEDS_CLARIFICATION | APPROVED | REJECTED | CANCELLED | EXPIRED | STALE */
    private String status;
    private int currentStage;
    private List<Stage> stages = new ArrayList<>();
    private Instant createdAt;
    private Instant expiresAt;
    private Instant decidedAt;
    private Integer reminderAfterHours;
    private Integer escalateAfterHours;
    /** What the module's handler did once the request was decided (set once). */
    private String outcome;
    private List<Event> history = new ArrayList<>();
    /** Counts every change, so two writers can never both win. */
    private long rev;

    @Data
    public static class Stage {
        private String name;
        /** ALL: every approver must approve. ANY: the first approval is enough. */
        private String mode = "ALL";
        /** WAITING | APPROVED | REJECTED */
        private String status = "WAITING";
        private Instant askedAt;
        private List<Approver> approvers = new ArrayList<>();
    }

    @Data
    public static class Approver {
        private String email;
        /** WAITING | APPROVED | REJECTED | REVOKED (no longer allowed to decide) | SUPERSEDED (another approver in an ANY stage decided first) */
        private String status = "WAITING";
        private String comment;
        private Instant decidedAt;
        /** Who actually decided: the approver, someone they delegated to, or the approver through the e-mailed link. */
        private String decidedBy;
        /** SCREEN | DELEGATE | LINK */
        private String decidedVia;
        private Instant remindedAt;
        private String addedBecause;
        @JsonIgnore private String tokenHash;
        @JsonIgnore private Instant tokenExpiresAt;
    }

    @Data
    public static class Event {
        private Instant at;
        private String actor;
        private String action;
        private String detail;
    }
}
