package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A kind of expense claim the company accepts, with its limits. While at least one category is active, a claim must name one of them.
 * Limits are checked when a claim is submitted and again at approval, against the limit in force then (lowering a limit can block a claim already submitted).
 */
@Data
@Document("pay_claim_categories")
public class PayClaimCategory {
    @Id private String id;
    private String organizationId;
    private String name;
    /** Lower-cased name, for the unique index. */
    private String nameKey;
    /** The most one claim may be for; null means no limit. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal perClaimLimit;
    /** The most one person may claim in this category for expenses dated in one calendar month; null means no limit. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal monthlyLimit;
    /** Whether a reimbursement in this category counts toward income tax and professional tax. Whether it should is for the company's tax adviser to say; nothing here assumes. */
    private boolean taxable;
    /** A claim in this category can't be approved until at least one receipt is attached. */
    private boolean receiptRequired;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
}
