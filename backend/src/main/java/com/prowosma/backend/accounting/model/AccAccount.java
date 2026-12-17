package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One account in a workspace's chart of accounts. Group accounts organise; only non-group (ledger) accounts take postings. */
@Data
@Document("acc_accounts")
public class AccAccount {
    @Id private String id;
    private String organizationId;
    private String code;
    private String name;
    /** ASSET, LIABILITY, EQUITY, INCOME or EXPENSE. */
    private String rootType;
    private String parentId;
    private boolean group;
    private boolean active = true;
    private String description;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;
}
