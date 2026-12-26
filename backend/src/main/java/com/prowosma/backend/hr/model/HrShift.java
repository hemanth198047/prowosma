package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_shifts")
public class HrShift {
    @Id private String id;
    private String organizationId;
    private String name;
    /** HH:mm in the shift's own time zone. An overnight shift has an end earlier than its start. */
    private String startTime;
    private String endTime;
    private int graceMinutes;
    /** ISO day numbers worked, 1 = Monday to 7 = Sunday. */
    private java.util.List<Integer> workdays = new java.util.ArrayList<>();
    private String timezone = "UTC";
    /** Minutes worked for a full day; 0 means no day-length rule. At or above it the day is full. */
    private int fullDayMinutes;
    /** Minutes worked for at least a half day (only with a full-day rule). Below it the day is short and counts as absent for pay review. */
    private int halfDayMinutes;
    private boolean active = true;
}
