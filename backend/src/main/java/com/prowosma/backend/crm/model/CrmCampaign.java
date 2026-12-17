package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_campaigns")
public class CrmCampaign extends CrmBase {
    private String name;
    /** EMAIL | EVENT | WEBINAR | ADS | SOCIAL | CONTENT | OTHER */
    private String type = "OTHER";
    /** PLANNED | ACTIVE | COMPLETED | CANCELLED */
    private String status = "PLANNED";
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal budget;
    private BigDecimal actualCost;
    private String currency = "INR";
    private String goal;
    private String description;
}
