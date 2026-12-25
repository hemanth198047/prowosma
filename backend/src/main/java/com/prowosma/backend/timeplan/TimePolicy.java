package com.prowosma.backend.timeplan;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One per workspace (id = workspace id): how billable time is rounded and when time counts as overtime. */
@Data
@Document("time_policy")
public class TimePolicy {
    @Id private String id;
    private String organizationId;
    private String roundingMode = "NONE";
    private int incrementMin = 1;
    /** Any non-zero billable entry is billed as at least this many minutes (0 = no minimum). */
    private int minimumMin = 0;
    /** Overtime starts after this many minutes in a day / a week (0 = not used). */
    private int dailyOvertimeMin = 0;
    private int weeklyOvertimeMin = 0;
    private String updatedBy;
}
