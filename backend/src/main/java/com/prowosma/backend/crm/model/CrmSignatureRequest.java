package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A link a customer can open to accept or decline one quote. Only the hash of the link token is kept. */
@Data
@Document(collection = "crm_signature_requests")
public class CrmSignatureRequest {
    @Id private String id;
    private String organizationId;
    private String quoteId;
    private String quoteNumber;
    private String tokenHash;
    /** PENDING | SIGNED | DECLINED | CANCELLED */
    private String status = "PENDING";
    private Instant expiresAt;
    private String requestedBy;
    private Instant createdAt;
    private String signerEmail;
    /** Fingerprint of the quote as the customer saw it. If the quote changes the link stops working. */
    private String documentHash;
    private String signerName;
    private Instant decidedAt;
    private String decidedFromIp;
    private String decidedUserAgent;
    private String declineReason;
}
