package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Grants HR administration to a workspace member who isn't an owner or admin. Everyone else is an employee. */
@Data
@Document("hr_member_roles")
public class HrMemberRole {
    @Id private String id;
    private String organizationId;
    private String email;
    private String role;   // HR_ADMIN
}
