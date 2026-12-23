package com.prowosma.backend.ops;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Makes a workspace member a manager of one operations module (inventory or procurement) without making them a workspace admin. */
@Data
@Document("ops_roles")
public class OpsRole {
    @Id private String id;
    private String organizationId;
    private String module;
    private String email;
}
