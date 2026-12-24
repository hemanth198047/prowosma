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
}
