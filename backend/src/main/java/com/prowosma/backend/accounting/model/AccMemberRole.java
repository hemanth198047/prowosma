package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** The accounting role an admin gave a workspace member (ACCOUNTANT or VIEWER). Owners and admins need none. */
@Data
@Document("acc_member_roles")
public class AccMemberRole {
    @Id private String id;
    private String organizationId;
    private String email;
    private String role;
    private String grantedBy;
    private Instant grantedAt;
}
