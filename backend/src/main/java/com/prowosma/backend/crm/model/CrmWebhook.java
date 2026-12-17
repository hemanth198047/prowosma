package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** An address that receives CRM events. The signing secret is stored here and never sent to the browser or written to the audit trail. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_webhooks")
public class CrmWebhook extends CrmBase {
    private String name;
    private String url;
    private boolean enabled = true;
    /** LEAD_CREATED, DEAL_CREATED, DEAL_STAGE_CHANGED, TICKET_CREATED */
    private List<String> events = new ArrayList<>();
    private String secret;
    private Instant lastDeliveryAt;
    private String lastStatus;
    private int consecutiveFailures;
}
