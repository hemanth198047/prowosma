package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A person's CRM role, when an admin has set one. Without it they get the default for their workspace role. Unique per workspace and email. */
@Data
@Document(collection = "crm_member_roles")
public class CrmMemberRole {
    @Id private String id;
    private String organizationId;
    private String email;
    private String role;
    private String updatedBy;
    private Instant updatedAt;
}
