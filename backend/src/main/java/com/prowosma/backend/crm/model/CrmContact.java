package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_contacts")
public class CrmContact extends CrmBase {
    private String firstName;
    private String lastName;
    private String displayName;
    /** Normalised (lower-case) addresses; the first is the primary one. */
    private List<String> emails = new ArrayList<>();
    private List<String> phones = new ArrayList<>();
    /** Last 10 digits of each phone, set by the server, for duplicate checks. */
    private List<String> phoneKeys = new ArrayList<>();
    private String jobTitle;
    private String department;
    private String primaryCompanyId;
    private List<String> companyIds = new ArrayList<>();
    private String city;
    private String country;
    private String timezone;
    private String language;
    /** EMAIL | PHONE | WHATSAPP | MEETING */
    private String preferredChannel;
    private String lifecycleStage = "LEAD";
    /** ACTIVE | INACTIVE */
    private String status = "ACTIVE";
    /** DECISION_MAKER | INFLUENCER | CHAMPION | BILLING | TECHNICAL | PROCUREMENT | EXECUTIVE_SPONSOR */
    private List<String> roles = new ArrayList<>();
    private Integer relationshipStrength;   // 1-5
    private boolean marketingConsent;
    private Instant consentAt;
    private String consentSource;
    private boolean unsubscribed;
    private String linkedinUrl;
    private String leadId;                  // set when created by converting a lead
}
