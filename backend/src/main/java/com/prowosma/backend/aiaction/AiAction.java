package com.prowosma.backend.aiaction;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** One action an AI assistant proposed on behalf of a person, from proposal to execution or rollback. */
@Data
@Document(collection = "ai_actions")
public class AiAction {
    @Id private String id;
    private String organizationId;
    private String type;
    /** The person the AI acts for. Never the AI itself. */
    private String requestedBy;
    private String justification;
    private String idempotencyKey;
    /** What to change: {ids: [...], changes: {field: value}} or {text}. */
    private Map<String, Object> params = new LinkedHashMap<>();
    private int level;
    /**
     * PROPOSED | AWAITING_APPROVAL | EXECUTING | EXECUTED | FAILED | REJECTED | CANCELLED | EXPIRED | BLOCKED | BLOCKED_CHANGED | BLOCKED_POLICY | BLOCKED_PERMISSION | SUPERSEDED | ROLLED_BACK
     */
    private String status;
    private String statusDetail;
    private String approvalId;
    /** Fingerprint of the exact action and the exact versions of the records it touches. Approval is bound to it. */
    private String payloadHash;
    private Map<String, Object> preview = new LinkedHashMap<>();
    /** {id, type, name, versionBefore, versionAfter, previous: {field: value}} for every record changed, kept for rollback. */
    private List<Map<String, Object>> applied = new ArrayList<>();
    private String result;
    private String supersedes;
    private String modifiedBy;
    private Instant createdAt;
    private Instant executedAt;
    private Instant rolledBackAt;
    private String rolledBackBy;
    private List<Map<String, String>> history = new ArrayList<>();
}
