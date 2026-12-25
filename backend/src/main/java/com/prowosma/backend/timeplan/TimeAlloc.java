package com.prowosma.backend.timeplan;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A planned amount of a person's time on a project: hours per week between two dates. This is the demand side of capacity planning. */
@Data
@Document("time_alloc")
public class TimeAlloc {
    @Id private String id;
    private String organizationId;
    private String projectId;
    private String email;
    private double hoursPerWeek;
    /** yyyy-MM-dd, inclusive. */
    private String fromDate;
    private String toDate;
    private String note;
    private String createdBy;
}
