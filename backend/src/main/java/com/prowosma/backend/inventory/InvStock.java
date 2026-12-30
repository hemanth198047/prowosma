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
    /** null = weighted average (the original method). FIFO or SPECIFIC means the row carries cost layers; set when the row is created or by a controlled method change, never derived live. */
    private String method;
    /** Cost layers (FIFO and SPECIFIC only): they always add up to onHand. */
    private java.util.List<Layer> layers = new java.util.ArrayList<>();
    @org.springframework.data.annotation.Version private Long version;

    @Data
    public static class Layer {
        private String id;
        private String lotNo;
        /** The receipt reference the layer came from, so a failed receipt can be undone exactly. */
        private String ref;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal qty;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitCost;
        private java.time.Instant at;
    }
}
