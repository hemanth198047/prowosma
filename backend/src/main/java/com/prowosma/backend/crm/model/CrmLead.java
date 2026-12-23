package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_leads")
public class CrmLead extends CrmBase {
    private String firstName;
    private String lastName;
    private String displayName;
    private String email;                 // normalised
    private String phone;
    private String phoneKey;
    private String jobTitle;
    private String companyName;
    private String website;
    private String domain;
    /** The marketing campaign this lead came from, for attribution. */
    private String campaignId;
    private String industry;
    private String country;
    /** WEBSITE_FORM | MANUAL | CSV_IMPORT | EMAIL | REFERRAL | ADVERTISEMENT | SOCIAL | EVENT | WEBINAR | PARTNER | PHONE_ENQUIRY | LANDING_PAGE | API | INTEGRATION | OTHER */
    private String source = "MANUAL";
    /** NEW | ASSIGNED | CONTACTED | WORKING | QUALIFIED | NURTURING | DISQUALIFIED | CONVERTED | REOPENED */
    private String status = "NEW";
    private BigDecimal budget;
    private String currency;
    private String notes;
    private String disqualifiedReason;

    private int score;
    /** COLD | WARM | HOT */
    private String scoreCategory = "COLD";
    private int scoreModelVersion;
    private List<Map<String, Object>> scoreExplanation = new ArrayList<>();

    private Instant assignedAt;
    private Instant firstResponseAt;
    private Instant lastActivityAt;
    private Instant convertedAt;
    private String convertedCompanyId;
    private String convertedContactId;
    private String convertedDealId;
    private Map<String, String> utm = new LinkedHashMap<>();
    /** Set only by a lead form where the person ticked the consent box; the wording they agreed to is kept as evidence. */
    private boolean marketingConsent;
    private Instant consentAt;
    private String consentSource;
    private String consentText;
}
