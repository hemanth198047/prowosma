package com.prowosma.backend.bi;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

/** A metric's latest value on a day, recorded when someone opens the dashboard. The id is workspace:metric:day, so there is one per day. */
@Data
@Document("bi_snapshots")
public class BiSnapshot {
    @Id private String id;
    private String organizationId;
    private String metric;
    private String day;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal value;
}
