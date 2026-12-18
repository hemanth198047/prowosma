package com.prowosma.backend.hr.model;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Leave amounts are stored in half-days (an integer) so they are exact and can be changed with an atomic conditional update. */
@Data
@Document("hr_leave_requests")
public class HrLeaveRequest {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String typeId;
    private String fromDate;
    private String toDate;
    private boolean halfDay;
    private long halves;
    private String reason;
    private String status = "PENDING";
    private String decidedBy;
    private String decisionNote;
    private String decidedAt;
    private java.time.Instant createdAt;
}
