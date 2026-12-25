package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

/** An employee's request to change a protected detail of their own record (legal name, date of birth, national id). HR decides; nothing changes until approved. */
@Data
@Document("hr_change_requests")
public class HrChangeRequest {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** field name to the value being asked for. */
    private Map<String, String> requested;
    /** field name to the value on the record when the request was made. */
    private Map<String, String> current;
    private String reason;
    /** PENDING, APPROVED, REJECTED or CANCELLED. */
    private String status = "PENDING";
    private String decidedBy;
    private String decisionNote;
    private Instant createdAt;
    private Instant decidedAt;
}
