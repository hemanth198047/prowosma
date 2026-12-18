package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A journal entry that will be reversed on a future date (accruals, prepayments). The reversal itself is an ordinary REVERSAL entry. */
@Data
@Document("acc_scheduled_reversals")
public class AccScheduledReversal {
    @Id private String id;
    private String organizationId;
    private String entryId;
    private String entryLabel;
    private String entryDate;
    private String reverseOn;
    /** PENDING, RUNNING, DONE, FAILED or CANCELLED. */
    private String status = "PENDING";
    private String error;
    private String reversalEntryId;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant finishedAt;
}
