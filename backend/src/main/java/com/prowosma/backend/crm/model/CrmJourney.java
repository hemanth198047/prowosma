package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/**
 * A timed sequence of internal steps (wait, follow-up task, tag, note to a team member) applied to everyone in a marketing list.
 * A journey never e-mails the people in the list: customer mail goes out through the company's own sending provider.
 */
@Data
@Document("crm_journeys")
@CompoundIndex(name = "org_name", def = "{'organizationId':1,'name':1}", unique = true)
public class CrmJourney {
    @Id private String id;
    private String organizationId;
    private String name;
    private String listId;
    /** DRAFT | ACTIVE | PAUSED */
    private String status = "DRAFT";
    private List<Step> steps = new ArrayList<>();
    /** Optional entry conditions on the record (for example score GT 50, status EQUALS QUALIFIED). Checked at every run, so a person who starts to match later is enrolled then. Empty: everyone in the list. */
    private List<Cond> entry = new ArrayList<>();
    @Data public static class Cond { private String field; private String op; private String value; }
    private String createdBy;
    private Instant createdAt;
    private Instant lastRunAt;

    /** type: WAIT (params.days) | CREATE_FOLLOW_UP | ADD_TAG | SEND_EMAIL (to a team member only), the last three with the same params as an automation rule. */
    @Data public static class Step { private String type; private Map<String, String> params = new LinkedHashMap<>(); }
}
