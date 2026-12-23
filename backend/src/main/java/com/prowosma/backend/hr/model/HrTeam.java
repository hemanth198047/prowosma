package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_teams")
public class HrTeam {
    @Id private String id;
    private String organizationId;
    private String name;
    private String description;
    private String leadId;
    private java.util.List<String> memberIds = new java.util.ArrayList<>();
    private boolean active = true;
}
