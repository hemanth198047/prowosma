package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A file kept on an employee's record (contract, offer letter, ID proof, certificate). Visible only to HR and the employee; managers never see these. */
@Data
@Document("hr_documents")
public class HrDocument {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** CONTRACT, OFFER_LETTER, ID_PROOF, CERTIFICATE or OTHER. */
    private String category;
    private String title;
    /** The name the file system or bucket knows it by (a random UUID plus the extension), never shown or accepted from a client. */
    private String storedName;
    private String originalName;
    private String contentType;
    private long size;
    /** Optional date (yyyy-MM-dd) after which the document is no longer valid: an ID proof, a work permit, a certificate. */
    private String expiresOn;
    private String uploadedBy;
    private Instant uploadedAt;
    /** 1 for the first file; each new version raises it. The fields above always describe the latest version. */
    private int version = 1;
    /** Earlier versions, oldest first. Their files are kept until the document is removed. */
    private java.util.List<Version> history = new java.util.ArrayList<>();
    /** HR or EMPLOYEE: who put the document on the record. */
    private String source = "HR";
    /** Null counts as verified (documents from before this existed). Employee uploads start unverified until HR checks them. */
    private Boolean verified;
    private String verifiedBy;
    private Instant verifiedAt;
    /** Date (yyyy-MM-dd) the last expiry reminder email was sent, so the same document is not mailed again too soon. */
    private String lastReminderOn;

    @Data
    public static class Version {
        private int version;
        private String storedName;
        private String originalName;
        private String contentType;
        private long size;
        private String uploadedBy;
        private Instant uploadedAt;
    }
}
