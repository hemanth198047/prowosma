package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A job title with an optional grade, e.g. "Senior Engineer", grade "L5". */
@Data
@Document("hr_designations")
public class HrDesignation {
    @Id private String id;
    private String organizationId;
    private String title;
    private String grade;
    private boolean active = true;
    private Instant createdAt;
}
