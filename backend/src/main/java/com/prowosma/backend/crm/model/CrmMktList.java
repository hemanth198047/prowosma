package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** A marketing list: a fixed set of records, or a rule that is re-evaluated each time (a segment). */
@Data
@Document("crm_mkt_lists")
@CompoundIndex(name = "org_name", def = "{'organizationId':1,'name':1}", unique = true)
public class CrmMktList {
    @Id private String id;
    private String organizationId;
    private String name;
    /** CONTACT | LEAD */
    private String kind = "CONTACT";
    /** STATIC | DYNAMIC */
    private String mode = "DYNAMIC";
    /** Dynamic only. Contacts: lifecycleStage, country, tag. Leads: source, country, campaignId, status, tag. */
    private Map<String, String> criteria = new LinkedHashMap<>();
    /** Static only. */
    private List<String> memberIds = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;
}
