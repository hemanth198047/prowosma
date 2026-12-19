package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_attendance_fixes")
public class HrAttendanceFix {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String date;
    /** HH:mm in the shift time zone. */
    private String inTime;
    private String outTime;
    private String reason;
    private String status = "PENDING";
    private String decidedBy;
    private String decisionNote;
    private java.time.Instant createdAt;
    private java.time.Instant decidedAt;
}
