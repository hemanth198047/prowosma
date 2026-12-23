package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.*;

/** One document per workspace (id = workspace id): assignment groups, routing, escalation and the public form. */
@Data
@Document("crm_desk_config")
public class CrmDeskConfig {
    @Id private String id;
    private List<Group> groups = new ArrayList<>();
    /** Ticket category (lower-case) to group id. */
    private Map<String, String> routes = new LinkedHashMap<>();
    private String defaultGroupId;
    /** Where a ticket goes when it stays breached for escalateAfterMinutes after being flagged. */
    private String escalateToEmail;
    private int escalateAfterMinutes = 60;
    private boolean escalationEnabled;
    private boolean webFormEnabled;
    private String webFormKey;
    private String webDefaultAssignee;
    private String updatedBy;

    @Data
    public static class Group {
        private String id;
        private String name;
        private List<String> members = new ArrayList<>();
    }
}
