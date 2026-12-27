package com.prowosma.backend.procurement;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** A goods receipt: what actually arrived against an order, and when. Append-only. */
@Data
@Document("prc_receipts")
public class PrcReceipt {
    @Id private String id;
    private String organizationId;
    private String orderId;
    private String note;
    private List<Line> lines = new ArrayList<>();
    private String by;
    private java.time.Instant at;
    /** The draft supplier bill made from this receipt (set once; "PENDING" while it is being made). */
    private String billId;
    /** The supplier's own invoice file: name, size, who and when, and the private storage name (never shown). */
    private java.util.Map<String, Object> invoiceFile;

    @Data
    public static class Line {
        private String itemId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal quantity;
    }
}
