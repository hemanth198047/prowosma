package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document(collection = "crm_webhook_deliveries")
public class CrmWebhookDelivery {
    @Id private String id;
    private String organizationId;
    private String webhookId;
    private String event;
    private String recordId;
    /** DELIVERED | FAILED | BLOCKED */
    private String status;
    private Integer httpStatus;
    private String message;
    private Instant at;
}
