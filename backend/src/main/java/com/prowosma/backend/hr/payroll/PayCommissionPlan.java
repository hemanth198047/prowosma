package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** How commission is worked out for a role, product or team: which sales count, what must be reached, the rates and how often it is paid. Edited only until a statement uses it. */
@Data
@Document("pay_commission_plans")
public class PayCommissionPlan {
    @Id private String id;
    private String organizationId;
    private String name;
    /** Empty means everyone. Otherwise the person's designation, department and the credit's product tag must each be in the list that is set. */
    private List<String> designationIds = new ArrayList<>();
    private List<String> departmentIds = new ArrayList<>();
    private List<String> productTags = new ArrayList<>();
    /** MARGINAL: each rate applies only to the sales inside its band. WHOLE: the rate of the band the total reaches applies to all of it. */
    private String tierMode = "MARGINAL";
    private List<Tier> tiers = new ArrayList<>();
    /** Nothing is paid until the period's eligible net sales reach this. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal threshold = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal target;
    /** Extra rate on the sales above the target, when a target is set. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal acceleratorPercent;
    /** MONTHLY or QUARTERLY (calendar quarters). */
    private String payoutPeriod = "MONTHLY";
    /** Whether the commission earning is taxable. A company decision recorded here; no tax is worked out in this plan. */
    private Boolean taxable;
    /** First month the plan applies (yyyy-MM), and the last (null while open). */
    private String effectiveFrom;
    private String effectiveTo;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;

    @Data public static class Tier {
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal from;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal ratePercent;
    }
}
