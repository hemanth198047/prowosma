package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** "When {event} and all conditions hold, do these actions." Managed by CRM admins only. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_automation_rules")
public class CrmAutomationRule extends CrmBase {
    private String name;
    private boolean enabled = true;
    /** LEAD_CREATED | DEAL_CREATED | DEAL_STAGE_CHANGED | TICKET_CREATED */
    private String event;
    private List<Cond> conditions = new ArrayList<>();
    private List<Act> actions = new ArrayList<>();
    private Instant lastRunAt;

    @Data public static class Cond { private String field; private String op; private String value; }
    @Data public static class Act { private String type; private Map<String, String> params = new LinkedHashMap<>(); }
}
