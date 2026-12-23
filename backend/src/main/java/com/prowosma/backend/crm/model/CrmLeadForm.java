package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A public lead-capture form. The id is a random key that appears in the form's link. */
@Data
@Document("crm_lead_forms")
public class CrmLeadForm {
    @Id private String id;
    private String organizationId;
    private String name;
    private String campaignId;
    /** WEBSITE_FORM | LANDING_PAGE */
    private String source = "WEBSITE_FORM";
    /** New leads from this form are assigned to this person. */
    private String ownerEmail;
    private boolean requireConsent = true;
    /** The exact wording next to the consent box. A copy is saved with every lead that ticks it. */
    private String consentText = "I agree to receive marketing messages. I can unsubscribe at any time.";
    private boolean enabled = true;
    private long submissions;
    private String createdBy;
    private Instant createdAt;
}
