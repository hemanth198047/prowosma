package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_deals")
public class CrmDeal extends CrmBase {
    private String name;
    private String companyId;
    private List<String> contactIds = new ArrayList<>();
    private String leadId;
    /** The partner who sourced or sold this deal, if any. */
    private String partnerId;
    private String pipelineId;
    private String stageId;
    private Instant stageEnteredAt;
    private BigDecimal amount;
    private String currency;
    /** 0-100; follows the stage unless the owner sets it by hand. */
    private int probability;
    private boolean probabilityManual;
    private LocalDate expectedCloseDate;
    private LocalDate actualCloseDate;
    /** NEW_BUSINESS | RENEWAL | UPSELL | CROSS_SELL | EXPANSION | PARTNER_SALE */
    private String dealType = "NEW_BUSINESS";
    private String source;
    /** OPEN | WON | LOST (follows the stage type) */
    private String status = "OPEN";
    private String lostReason;
    private String winReason;
    private String nextStep;
    private String description;
    private List<String> competitors = new ArrayList<>();
    private List<String> risks = new ArrayList<>();
    private List<String> teamEmails = new ArrayList<>();
    private BigDecimal recurringAmount;
    private BigDecimal oneTimeAmount;
    private String projectId;               // Prowosma project created from this deal (never copied into the CRM)
}
