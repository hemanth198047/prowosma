package com.prowosma.backend.inventory;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import java.math.BigDecimal;

@Data
@Document("inv_items")
public class InvItem {
    @Id private String id;
    private String organizationId;
    private String sku;
    private String name;
    private String barcode;
    private String category;
    /** Unit of measure, e.g. pcs, kg. */
    private String uom = "pcs";
    /** GOODS are counted in stock; SERVICE items have no stock. */
    private String kind = "GOODS";
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal reorderLevel = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal reorderQuantity = BigDecimal.ZERO;
    /** NONE, BATCH (lot number, optional expiry) or SERIAL (each unit has its own number). */
    private String tracking = "NONE";
    /** BATCH items only: a receipt must carry an expiry date. */
    private boolean expiryRequired = false;
    private boolean active = true;
    private java.time.Instant createdAt;
}
