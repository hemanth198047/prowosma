package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Support tiers: a named set of response and resolution targets per ticket priority, and which customer companies are on which tier.
 * A ticket for a company on a tier uses that tier's target for its priority; any priority the tier leaves out, and every other ticket, uses the standard targets.
 * The id is the workspace id.
 */
@Data
@Document("crm_sla_tiers")
public class CrmSlaTiers {
    @Id private String id;
    private List<Tier> tiers = new ArrayList<>();
    /** Company id to tier name. */
    private Map<String, String> assignments = new LinkedHashMap<>();
    private String updatedBy;

    @Data public static class Tier {
        private String name;
        /** Priority (LOW, MEDIUM, HIGH, URGENT) to its targets. */
        private Map<String, Target> targets = new LinkedHashMap<>();
    }
    @Data public static class Target { private int responseHours; private int resolutionHours; }
}
