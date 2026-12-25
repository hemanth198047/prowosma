package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A competency a role (designation) needs: a skill or certification at a minimum level. One row per role and skill. */
@Data
@Document("hr_role_requirements")
public class HrRoleRequirement {
    @Id private String id;
    private String organizationId;
    private String designationId;
    private String skillId;
    /** 1 (beginner) to 5 (expert). */
    private int requiredLevel;
    private String updatedBy;
    private Instant updatedAt;
}
