package com.prowosma.backend.inventory;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import java.math.BigDecimal;

@Data
@Document("inv_stock")
public class InvStock {
    @Id private String id;
    private String organizationId;
    private String itemId;
    private String warehouseId;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal onHand = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal reserved = BigDecimal.ZERO;
    /** Weighted average cost per unit. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal avgCost = BigDecimal.ZERO;
    @org.springframework.data.annotation.Version private Long version;
}
