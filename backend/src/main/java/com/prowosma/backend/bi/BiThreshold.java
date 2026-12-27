package com.prowosma.backend.bi;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

/** An alert line on one metric: it shows as breached while the value is above (GT) or below (LT) the limit. The id is workspace:metric. */
@Data
@Document("bi_thresholds")
public class BiThreshold {
    @Id private String id;
    private String organizationId;
    private String metric;
    private String op;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal value;
    private String setBy;
    /** The day this limit started being breached (null while it is not): one e-mail per stretch of breach, sent to the person who set the limit. */
    private String breachedSince;
}
