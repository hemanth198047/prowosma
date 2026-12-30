package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** Who gets credit for an issued sales invoice (all of it, or one line), what share, and under which product tag. The invoice itself is never edited. */
@Data
@Document("pay_sales_credits")
public class PaySalesCredit {
    @Id private String id;
    private String organizationId;
    private String invoiceId;
    private String invoiceLabel;
    /** Null = the whole invoice; otherwise the zero-based invoice line. */
    private Integer lineIndex;
    private String employeeId;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal splitPercent;
    private String productTag;
    private String note;
    private boolean voided;
    private String voidedBy;
    private String createdBy;
    private Instant createdAt;
}
