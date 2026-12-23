package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_requisitions")
public class RecRequisition {
    @Id private String id;
    private String organizationId;
    private String title;
    private String departmentId;
    private String designationId;
    private int headcount = 1;
    private int filled;
    private String justification;
    /** DRAFT, PENDING, APPROVED, REJECTED or CLOSED. */
    private String status = "DRAFT";
    private String requestedBy;
    private String decidedBy;
    private String decisionNote;
    private java.time.Instant createdAt;
}
