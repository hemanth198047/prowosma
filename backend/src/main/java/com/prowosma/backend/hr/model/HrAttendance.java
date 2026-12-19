package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_attendance")
public class HrAttendance {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String date;
    private String shiftId;
    private java.time.Instant checkIn;
    private java.time.Instant checkOut;
    private long workedMinutes;
    private long lateMinutes;
    /** SELF for a real check-in, CORRECTED when an approved correction set the times. */
    private String source = "SELF";
}
