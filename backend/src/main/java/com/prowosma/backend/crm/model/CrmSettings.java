package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One document per workspace. Missing values fall back to the defaults in the services, so a new workspace works without setup. */
@Data
@Document(collection = "crm_settings")
public class CrmSettings {
    @Id private String id;
    private String organizationId;
    /** MANUAL | ROUND_ROBIN */
    private String leadAssignmentMode = "MANUAL";
    private List<String> leadOwners = new ArrayList<>();
    private int roundRobinCursor;
    private int leadScoreVersion = 1;
    private List<ScoreRule> scoreRules = new ArrayList<>();
    private int scoreWarm = 25;
    private int scoreHot = 50;
    private String defaultCurrency = "INR";
    /** A discount above this share needs a second, different approver. Null means no second approver (one approval is enough). */
    private java.math.BigDecimal secondApprovalDiscountPct;
    /** Named approvers for the first approval (a discount above 15%). Empty: anyone with the quote approval right. */
    private List<String> quoteFirstApprovers = new ArrayList<>();
    /** Extra named approval levels above the first, in rising order of discount. A quote gets one stage for every level its discount is above. */
    private List<QuoteLevel> quoteLevels = new ArrayList<>();
    private List<String> lostReasons = new ArrayList<>();
    private Instant updatedAt;
    private String updatedBy;

    @Data
    public static class QuoteLevel {
        private String name;
        private java.math.BigDecimal fromDiscountPct;
        private List<String> approvers = new ArrayList<>();
    }

    @Data
    public static class ScoreRule {
        private String id;
        private String label;
        private String field;
        private String op;
        private String value;
        private int points;
    }
}
