package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A customer. */
@Data
@Document("acc_parties")
public class AccParty {
    @Id private String id;
    private String organizationId;
    private String name;
    private String email;
    private String taxId;
    private int termsDays = 30;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;
}
