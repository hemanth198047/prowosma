package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document("hr_departments")
public class HrDepartment {
    @Id private String id;
    private String organizationId;
    private String name;
    private String parentId;
    /** The employee who heads the department, or null. */
    private String headEmployeeId;
    private boolean active = true;
    private Instant createdAt;
    private Instant updatedAt;
}
