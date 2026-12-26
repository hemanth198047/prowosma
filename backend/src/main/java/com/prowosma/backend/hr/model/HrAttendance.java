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
    /** Minutes left before the shift ended; 0 when the person stayed to the end. */
    private long earlyLeaveMinutes;
    /** FULL, HALF or SHORT when the shift has a day-length rule; otherwise null. */
    private String dayType;
    /** SELF for a real check-in, CORRECTED when an approved correction set the times. */
    private String source = "SELF";
}
