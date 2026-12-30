package com.prowosma.backend.model;

import lombok.Data;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
public class TimeLog {
    private String id           = UUID.randomUUID().toString();
    private String description;
    private int    minutes;
    private boolean billable    = true;
    private double  hourlyRate  = 0.0;  // 0 = use project/workspace default
    private String  loggedBy;           // email of who logged the time
    private String  taskId;             // denormalised for reporting
    private String  projectId;          // denormalised for reporting
    private LocalDateTime loggedAt = LocalDateTime.now();
    /** Set when the time has been put on an invoice. Invoiced time can no longer be changed or deleted. */
    private String invoiceId;
    /** Set when someone corrected this entry: who, when and why (the first original values are kept in time_corrections). */
    private String correctedBy;
    private String correctionReason;
    /** Set when an old entry that had no person was mapped to one by an administrator (who, when, which batch). */
    private String attributedBy;
    private LocalDateTime attributedAt;
    private String attributionBatch;
}
