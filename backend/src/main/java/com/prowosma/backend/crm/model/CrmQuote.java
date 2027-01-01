package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_quotes")
public class CrmQuote extends CrmBase {
    private String number;
    private String dealId;
    private String companyId;
    private String contactId;
    private String title;
    /** When set, product prices come from this price book (a product it doesn't list sells at list price). */
    private String priceBookId;
    private String currency = "INR";
    private List<Line> lines = new ArrayList<>();
    /** Worked out by the server from the lines; a request can never set these. */
    private BigDecimal listTotal;
    private BigDecimal discountTotal;
    private BigDecimal subtotal;
    private BigDecimal taxTotal;
    private BigDecimal total;
    private BigDecimal maxDiscountPct;
    private boolean needsApproval;
    /** DRAFT | PENDING_APPROVAL | APPROVED | SENT | ACCEPTED | REJECTED | DECLINED | EXPIRED */
    private String status = "DRAFT";
    private LocalDate validUntil;
    private String terms;
    private String notes;
    private String approvalRequestedBy;
    private Instant approvalRequestedAt;
    private String approvedBy;
    private Instant approvedAt;
    /** How many different people must approve (set when the quote is submitted) and who has so far. */
    private int approvalsRequired;
    private List<Approval> approvals = new ArrayList<>();

    @Data
    public static class Approval {
        private String by;
        private Instant at;
        private int stage;
    }
    /** One step of the approval chain this quote was submitted with. Empty approvers: anyone with the approval right. */
    @Data
    public static class Stage {
        private String name;
        private java.util.List<String> approvers = new java.util.ArrayList<>();
    }
    /** The chain as it stood when the quote was submitted. Empty on quotes submitted before chains existed (they use approvalsRequired alone). */
    private java.util.List<Stage> approvalStages = new java.util.ArrayList<>();
    /** The last request sent to an e-signature provider for this quote (provider, reference, status, test flag). The quote is not accepted by it. */
    private java.util.Map<String, Object> providerSignature;
    private String rejectionReason;
    private Instant sentAt;
    private Instant decidedAt;
    private String declineReason;
    private String contractId;

    @Data
    public static class Line {
        private String productId;
        private String description;
        private BigDecimal quantity = BigDecimal.ONE;
        private BigDecimal unitPrice;
        private BigDecimal discountPct = BigDecimal.ZERO;
        private BigDecimal taxPct = BigDecimal.ZERO;
        private BigDecimal netAmount;
        private BigDecimal taxAmount;
    }
}
