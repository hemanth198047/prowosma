package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A workspace's AI rules. The id is the workspace id. Prices are whatever the admin enters from their provider's price list; none are assumed. */
@Data
@Document("ai_limits")
public class AiLimits {
    @Id private String id;
    private String organizationId;
    /** Input plus output tokens allowed per calendar month (UTC). 0 means no cap. */
    private long monthlyTokenCap = 0;
    /** Input plus output tokens one person may use per calendar month (UTC), so one person cannot use up the whole workspace allowance. 0 means no limit. Counted for calls made while a person is signed in; background jobs are not counted against anyone. */
    private long perUserMonthlyTokenCap = 0;
    /** Mask emails, phone numbers, card numbers, Aadhaar-style and PAN-style numbers in what is sent to the model. */
    private boolean redact = false;
    private int retentionDays = 365;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal priceInPerMillion;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal priceOutPerMillion;
    private String currency;
    /** Money cap per calendar month (UTC), in the currency above, worked out from the prices an admin typed in. Needs both prices. null or 0 means no money cap. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal monthlyBudget;
    /** Tokens one background service (a feature that runs with nobody signed in, such as meeting processing) may use per month. 0 means no limit. */
    private long perServiceMonthlyTokenCap = 0;
    /** Emergency stop: while on, no AI call is made for this workspace. */
    private boolean killSwitch = false;
    private String killReason;
    private String killBy;
    private Instant killAt;
    /** What to do about text that tries to give the model orders: OFF, FLAG (count it, add a guard to the instructions) or BLOCK (refuse the call). */
    private String injectionMode = "FLAG";
    /** Keep answers for a while so the same person asking the same thing is not charged twice. Off unless an admin turns it on, because answers are then stored (encrypted). Never shared between people. */
    private boolean cacheEnabled = false;
    private int cacheHours = 24;
    /** DEFAULT keeps the order set in AI Settings. FREE_FIRST tries the providers named in freeTargets first and uses the others only once an admin has approved paid fallback. */
    private String routingMode = "DEFAULT";
    private java.util.List<String> freeTargets = new java.util.ArrayList<>();
    private boolean paidFallbackApproved = false;
    private String paidApprovedBy;
    private Instant paidApprovedAt;
    /** Feature key to the provider label that should answer it first. */
    private java.util.Map<String, String> featureRoutes = new java.util.HashMap<>();
}
