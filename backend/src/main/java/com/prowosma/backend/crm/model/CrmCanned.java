package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A saved reply. Placeholders {{ticket.number}}, {{ticket.subject}} and {{agent}} are filled in when it is used. */
@Data
@Document("crm_canned")
@CompoundIndex(name = "org_name", def = "{'organizationId':1,'name':1}", unique = true)
public class CrmCanned {
    @Id private String id;
    private String organizationId;
    private String name;
    private String body;
    private String category;
    private String createdBy;
    private Instant createdAt;
}
