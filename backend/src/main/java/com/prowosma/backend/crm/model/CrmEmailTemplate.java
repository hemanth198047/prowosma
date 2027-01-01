package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** A designed e-mail: a subject and an ordered list of blocks (heading, text, image, button, divider, spacer). The HTML is produced by the server, never stored. */
@Data
@Document("crm_email_templates")
@CompoundIndex(name = "org_name", def = "{'organizationId':1,'name':1}", unique = true)
public class CrmEmailTemplate {
    @Id private String id;
    private String organizationId;
    private String name;
    private String subject;
    private String preheader;
    private List<Map<String, Object>> blocks = new ArrayList<>();
    private String updatedBy;
    private Instant updatedAt;
}
