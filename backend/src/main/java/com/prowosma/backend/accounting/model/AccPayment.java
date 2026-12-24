package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** Money paid against a bill. Immutable; a mistake is corrected with a manual journal and a note, not by editing it. */
@Data
@Document("acc_payments")
public class AccPayment {
    @Id private String id;
    private String organizationId;
    private String billId;
    private String billLabel;
    private String partyId;
    private String date;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private long amountMinor;
    /** Foreign bills only: what left the bank in the base currency, the base value taken off the bill, and the exchange gain (+) or loss (-). */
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
