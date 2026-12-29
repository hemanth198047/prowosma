package com.prowosma.backend.inventory;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A batch (lot number, optional expiry) or one serial number of an item in a warehouse. The lots of an item in a warehouse always add up to its stock row; valuation stays the weighted average. */
@Data
@Document("inv_lots")
public class InvLot {
    @Id private String id;
    private String organizationId;
    private String itemId;
    private String warehouseId;
    /** The batch number, or the serial number for a serial-tracked item. */
    private String lotNo;
    /** ISO date, null when the batch doesn't expire. */
    private String expiryDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal onHand = BigDecimal.ZERO;
    private Instant receivedAt;
}
