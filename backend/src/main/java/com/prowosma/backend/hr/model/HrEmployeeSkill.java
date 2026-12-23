package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_employee_skills")
public class HrEmployeeSkill {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String skillId;
    /** 1 (beginner) to 5 (expert). */
    private int level;
    /** Certifications only. */
    private String issuedOn;
    private String expiresOn;
    private String note;
    private String updatedBy;
    private java.time.Instant updatedAt;
}
