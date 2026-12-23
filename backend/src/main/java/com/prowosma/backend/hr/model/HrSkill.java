package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_skills")
public class HrSkill {
    @Id private String id;
    private String organizationId;
    private String name;
    /** SKILL, or CERTIFICATION (which can expire). */
    private String kind = "SKILL";
    private boolean active = true;
}
