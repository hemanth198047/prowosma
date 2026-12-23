package com.prowosma.backend.files;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Data
@Document("file_folders")
public class FileFolder {
    @Id private String id;
    private String organizationId;
    private String parentId;
    private String name;
    private String ownerEmail;
    /** PRIVATE (owner, listed people, workspace admins) or WORKSPACE (everyone in the workspace can view). */
    private String visibility = "PRIVATE";
    /** Email to VIEW or EDIT. */
    private Map<String, String> acl = new HashMap<>();
    /** When true, a subfolder uses its parent's sharing. */
    private boolean inherit = true;
    private String projectId;
    private boolean deleted;
    private Instant deletedAt;
    private Instant createdAt;
}
