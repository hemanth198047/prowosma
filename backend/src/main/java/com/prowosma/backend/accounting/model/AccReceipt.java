package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** Money received against an invoice. Immutable; a mistake is corrected with a manual journal and a note, not by editing it. */
@Data
@Document("acc_receipts")
public class AccReceipt {
    @Id private String id;
    private String organizationId;
    private String invoiceId;
    private String invoiceLabel;
    private String partyId;
    private String date;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private long amountMinor;
    /** Foreign-currency receipts only: what reached the bank in the base currency, the base value taken off the invoice, and the exchange gain (+) or loss (-) between them. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal baseAmount;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal baseCarried;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal exchangeDifference;
    private String bankAccountId;
    private String reference;
    private String idempotencyKey;
    private String entryId;
    private String createdBy;
    private Instant createdAt;
}
