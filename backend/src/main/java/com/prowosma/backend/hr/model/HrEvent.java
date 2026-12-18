package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One entry of an employee's employment history. Append-only: never edited or deleted. It records names of departments, titles and managers,
 * and only the NAMES of personal fields that changed (never their values), so the history is safe to show to a manager.
 */
@Data
@Document("hr_events")
public class HrEvent {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** JOINED, CONFIRMED, DEPARTMENT_CHANGED, DESIGNATION_CHANGED, MANAGER_CHANGED, TYPE_CHANGED, PROFILE_UPDATED, TERMINATED. */
    private String type;
    private String effectiveDate;
    private String fromValue;
    private String toValue;
    private String note;
    private List<String> fields = new ArrayList<>();
    private String by;
    private Instant at;
}
