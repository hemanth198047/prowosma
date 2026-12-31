package com.prowosma.backend.files;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Document("file_items")
public class FileItem {
    @Id private String id;
    private String organizationId;
    /** Null means the creator's own "My files" space. */
    private String folderId;
    private String name;
    private String description;
    private String category;
    private List<String> tags = new ArrayList<>();
    private String createdBy;
    private List<Ver> versions = new ArrayList<>();
    private String lockedBy;
    private Instant lockedAt;
    /** While true the file can't be deleted for good, whatever else is set. */
    private boolean legalHold;
    private String legalHoldReason;
    /** yyyy-MM-dd. The file can't be deleted for good before this date. */
    private String retainUntil;
    /** yyyy-MM-dd. Informational: shows up in the expiring list. */
    private String expiresOn;
    /** Set on a file made by converting another: where it came from. The original is never changed. */
    private java.util.Map<String, Object> convertedFrom;
    private boolean deleted;
    private String deletedBy;
    private Instant deletedAt;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;

    @Data
    public static class Ver {
        private int number;
        private String storedName;
        private String contentType;
        private long size;
        private String sha256;
        private String uploadedBy;
        private Instant at;
        private String note;
        /** The words of a plain-text file (txt, md, csv, json, log), first 100,000 characters, kept so the library can search inside it. Null for every other kind of file. */
        @com.fasterxml.jackson.annotation.JsonIgnore private String text;
        /** PENDING, PROCESSING, INDEXED, EMPTY, UNSUPPORTED, OCR_UNAVAILABLE, ENCRYPTED, TOO_LARGE, FAILED or SUPERSEDED. Null on files uploaded before indexing existed. */
        private String textStatus;
        /** TEXT, PDF, WORD, SHEET, SLIDES or OCR: how the searchable text was read. */
        private String textMethod;
        private Instant textAt;
    }

    public Ver current() { return versions.isEmpty() ? null : versions.get(versions.size() - 1); }
}
