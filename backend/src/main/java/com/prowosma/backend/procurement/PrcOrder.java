package com.prowosma.backend.procurement;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
@Document("prc_orders")
public class PrcOrder {
    @Id private String id;
    private String organizationId;
    private String number;
    private String supplierId;
    private String warehouseId;
    private String currency;
    private String expectedDate;
    /** DRAFT, PENDING_APPROVAL, APPROVED, PARTIALLY_RECEIVED, RECEIVED, REJECTED or CANCELLED. */
    private String status = "DRAFT";
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total = BigDecimal.ZERO;
    private String createdBy;
    private String approvedBy;
    private String decisionNote;
    /** department, costCentre, project: what budget lines are matched on (lower case). */
    private java.util.Map<String, String> dimensions = new java.util.HashMap<>();
    /** Set when a finance approver approved it over budget, with their reason. */
    private String budgetOverrideReason;
    private java.time.Instant createdAt;
    private java.time.Instant receivedAt;
    @Version private Long version;

    @Data
    public static class Line {
        private String itemId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal quantity;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitPrice;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal received = BigDecimal.ZERO;
    }
}
