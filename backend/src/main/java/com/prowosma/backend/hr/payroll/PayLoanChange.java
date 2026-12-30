package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** A change to a loan that a second payroll administrator has to approve: moving a repayment, a part-repayment, undoing a payout, or correcting an earlier settlement posting. */
@Data
@Document("pay_loan_changes")
public class PayLoanChange {
    @Id private String id;
    private String organizationId;
    /** RESCHEDULE, PART_PAYMENT, REVERSE_PAYOUT or CORRECTION. */
    private String kind;
    private String loanId;
    private String employeeId;
    private Map<String, String> params = new LinkedHashMap<>();
    private String reason;
    /** The repayments that will exist after the change, fixed at request time. */
    private List<Plan> plan = new ArrayList<>();
    /** SUBMITTING, PENDING_APPROVAL, APPLYING, APPLIED, REJECTED, CANCELLED, STALE. */
    private String status;
    private String approvalId;
    private String applyError;
    private String version;
    private String slotKey;
    private String requestedBy;
    private Instant requestedAt;
    private String decidedNote;

    @Data public static class Plan { private String month; private String amount; private String principal; private String interest; }
}
