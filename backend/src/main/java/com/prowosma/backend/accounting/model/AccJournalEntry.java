package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A posted journal entry. It is immutable: there is no update or delete anywhere in the code. A mistake is corrected by a reversal entry
 * (which points back at the original) and then a new entry. The lines live inside this one document, so posting is a single atomic insert
 * that needs no multi-document transaction.
 */
@Data
@Document("acc_journal_entries")
public class AccJournalEntry {
    @Id private String id;
    private String organizationId;
    /** 1, 2, 3 … per workspace. */
    private long number;
    private String label;
    /** Accounting date, ISO yyyy-MM-dd. */
    private String date;
    private String memo;
    private String reference;
    private String currency;
    /** Set when the entry was entered in another currency: that currency, the rate to the base currency, the date of that rate and any cent-level rounding moved onto a line so the base amounts balance. Null for ordinary entries (= base currency, rate 1). */
    private String foreignCurrency;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal exchangeRate;
    private String rateDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal roundingAdjustment;
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total;
    /** The caller's key (or a generated one): the same key can never post twice. */
    private String idempotencyKey;
    /** Hash of the entry's content, so a repeated key with different content is refused instead of silently ignored. */
    private String fingerprint;
    /** MANUAL or REVERSAL. Later modules add their own sources (INVOICE, BILL, PAYROLL …). */
    private String kind = "MANUAL";
    private String reversesId;
    /** Set on a correcting entry: the posted entry it corrects (that entry itself is never edited). */
    private String correctsId;
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Line {
        private String accountId;
        private String accountCode;
        private String accountName;
        private String rootType;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal debit = BigDecimal.ZERO;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal credit = BigDecimal.ZERO;
        private String description;
        /** The amount in the entry's foreign currency (null on ordinary entries). The debit/credit above are always in the base currency. */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal foreignDebit;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal foreignCredit;
    }
}
