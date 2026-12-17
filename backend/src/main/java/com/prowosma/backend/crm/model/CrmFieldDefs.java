package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Custom field definitions of a workspace, per kind of record (COMPANY, CONTACT, LEAD, DEAL). */
@Data
@Document(collection = "crm_field_defs")
public class CrmFieldDefs {
    @Id private String id;
    private String organizationId;
    private Map<String, List<Def>> byKind = new LinkedHashMap<>();
    private Instant updatedAt;
    private String updatedBy;

    @Data
    public static class Def {
        private String key;
        private String label;
        private String type;
        private boolean required;
        private List<String> options = new ArrayList<>();
    }
}
