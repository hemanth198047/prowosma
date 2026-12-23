package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A reusable clause. Editing one raises its version; contracts already drafted keep the text they were drafted with. */
@Data
@Document("crm_clauses")
@CompoundIndex(name = "org_title", def = "{'organizationId':1,'title':1}", unique = true)
public class CrmClause {
    @Id private String id;
    private String organizationId;
    private String title;
    private String category;
    private String body;
    /** LOW | MEDIUM | HIGH: how much attention a lawyer should give it. */
    private String risk = "LOW";
    private int version = 1;
    private boolean active = true;
    private String updatedBy;
    private Instant updatedAt;
}
