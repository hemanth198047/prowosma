package com.prowosma.backend.inventory;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import java.math.BigDecimal;

@Data
@Document("inv_movements")
public class InvMovement {
    @Id private String id;
    private String organizationId;
    private String itemId;
    private String warehouseId;
    /** RECEIPT, ISSUE, ADJUSTMENT, TRANSFER_OUT or TRANSFER_IN. */
    private String type;
    /** Signed: positive adds stock, negative removes it. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal quantity;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitCost;
    private String reference;
    private String note;
    private String groupId;
    /** Batch number, or the serial number, this movement touched (a movement is split per batch or serial). */
    private String lotNo;
    private String by;
    private java.time.Instant at;
}
