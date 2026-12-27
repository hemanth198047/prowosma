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
    private int currentStep;
    /** PENDING | APPROVED | REJECTED | CANCELLED */
    private String status;
    /** What happened to the waiting actions once everyone approved. */
    private String outcome;
    private List<CrmAutomationRule.Act> afterApproval = new ArrayList<>();
    private Instant createdAt;
    private Instant decidedAt;

    @Data
    public static class Step {
        private String approverEmail;
        /** WAITING | APPROVED | REJECTED */
        private String status;
        private String comment;
        private Instant decidedAt;
    }
}
