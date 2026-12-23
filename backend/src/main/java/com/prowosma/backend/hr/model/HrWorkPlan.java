package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Where one person plans to work on one day. The id is workspace:employee:date, so there is one plan per person per day. */
@Data
@Document("hr_work_plans")
public class HrWorkPlan {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String date;
    /** IN_OFFICE | REMOTE | ON_LOCATION (the same modes attendance uses). */
    private String mode;
}
