package com.prowosma.backend.files;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A secret link to one file. Only a hash of the link's token is kept. */
@Data
@Document("file_shares")
public class FileShare {
    @Id private String id;
    private String organizationId;
    private String fileId;
    private String tokenHash;
    private String passwordHash;
    private Instant expiresAt;
    private Integer maxDownloads;
    private int downloads;
    private int failedAttempts;
    private boolean revoked;
    private String createdBy;
    private Instant createdAt;
}
