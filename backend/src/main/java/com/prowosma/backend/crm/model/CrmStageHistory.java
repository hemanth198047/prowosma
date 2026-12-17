package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** One move of a deal between stages. Append-only: it is how stage duration, velocity and slippage are worked out. */
@Data
@Document(collection = "crm_deal_stage_history")
public class CrmStageHistory {
    @Id private String id;
    private String organizationId;
    private String dealId;
    private String fromStageId;
    private String toStageId;
    private String fromStageName;
    private String toStageName;
    private String changedBy;
    private Instant changedAt;
    /** How long the deal stayed in the previous stage, in seconds (null for the first entry). */
    private Long secondsInPreviousStage;
    private BigDecimal amount;
    private String currency;
    private int probability;
    private LocalDate expectedCloseDate;
    private String note;
}
