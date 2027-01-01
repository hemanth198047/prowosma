package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * A contract's wording and its path to signature: versions, comments, approvals, signers and evidence.
 * What signing here proves is a typed name plus consent, a time, a network address and a fingerprint of the exact text (BASIC_ELECTRONIC).
 * It is not a certificate-backed or provider-backed signature.
 */
@Data
@Document("crm_contract_docs")
public class CrmContractDoc {
    @Id private String id;
    @Version private Long version;
    @Indexed private String organizationId;
    private String number;
    private String title;
    private String ownerEmail;
    private String companyId;
    /** The contract record (value, dates, renewal) this wording belongs to, if any. */
    private String contractId;
    private BigDecimal value;
    private String currency;
    /** DRAFT | IN_REVIEW | APPROVED | OUT_FOR_SIGNATURE | SIGNED | DECLINED | EXPIRED | VOIDED */
    private String status = "DRAFT";
    private List<Ver> versions = new ArrayList<>();
    private List<Remark> remarks = new ArrayList<>();
    private List<Approval> approvals = new ArrayList<>();
    private List<Signer> signers = new ArrayList<>();
    /** SEQUENTIAL | PARALLEL */
    private String signingMode = "SEQUENTIAL";
    private String sentHash;
    private Instant sentAt;
    private Instant expiresAt;
    private Instant signedAt;
    private String finalHash;
    private int remindersLogged;
    /** Set when signing runs through an e-signature provider adapter instead of the built-in typed-name links. TEST is a stand-in, not a certified provider. */
    private String providerId;
    private String providerRef;
    private String providerStatus;
    private int remindersEmailed;
    private Instant lastReminderAt;
    private List<Obligation> obligations = new ArrayList<>();
    private String voidReason;
    private Instant createdAt;
    private Instant updatedAt;

    @Data public static class Ver { private int n; private String body; private String hash; private String by; private Instant at; private String note; }
    @Data public static class Remark { private String id; private int versionN; private String by; private Instant at; private String text; private String quote; private boolean resolved; }
    @Data public static class Approval { private String approver; /** PENDING | APPROVED | REJECTED */ private String status = "PENDING"; private String comment; private Instant at; }
    @Data public static class Signer {
        private String id; private String name; private String email; private int order; private boolean requireInitials;
        /** PENDING | SIGNED | DECLINED */
        private String status = "PENDING";
        private String tokenHash; private String typedName; private String initials; private Instant at; private String ip; private String userAgent; private String declineReason;
    }
    @Data public static class Obligation { private String id; private String title; private String owner; private LocalDate dueDate; /** OPEN | DONE */ private String status = "OPEN"; private Instant doneAt; }
}
