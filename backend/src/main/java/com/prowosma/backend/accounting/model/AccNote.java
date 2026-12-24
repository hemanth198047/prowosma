package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A credit note (side SALES, against an invoice) or debit note (side PURCHASE, against a bill). It reduces what is still owed on the
 * document by reserving part of its total, exactly like a payment does, and posts the opposite of the original income or expense.
 * Immutable once written.
 */
@Data
@Document("acc_notes")
public class AccNote {
    @Id private String id;
    private String organizationId;
    private String side;            // SALES | PURCHASE
    private Long number;
    private String label;           // CN-000001 | DN-000001
    private String documentId;      // the invoice or bill
    private String documentLabel;
    private String partyId;
    private String date;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private long amountMinor;
    private String accountId;       // the income account credited back, or the expense account credited
    private String taxCodeId;    // optional: the amount is gross and contains this tax
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxAmount = BigDecimal.ZERO;
    /** Notes against a foreign-currency document are in that document's currency (amount, taxAmount) and use its booked rate. */
    private String baseCurrency;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal exchangeRate;
    /** The base-currency value taken off the document by this note (same carry-out rule as a receipt). Null on base-currency documents. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal baseCarried;
    private String reason;
    private String idempotencyKey;
    private String entryId;
    private String createdBy;
    private Instant createdAt;
}
