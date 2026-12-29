package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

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
}
