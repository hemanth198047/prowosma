package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Contract text with {{variables}}, plus clauses added after it in order. */
@Data
@Document("crm_contract_templates")
@CompoundIndex(name = "org_name", def = "{'organizationId':1,'name':1}", unique = true)
public class CrmContractTemplate {
    @Id private String id;
    private String organizationId;
    private String name;
    private String body;
    private List<String> clauseIds = new ArrayList<>();
    private boolean active = true;
    private String updatedBy;
    private Instant updatedAt;
}
