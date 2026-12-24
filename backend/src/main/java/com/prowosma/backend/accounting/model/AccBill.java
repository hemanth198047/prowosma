package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A purchase bill. A DRAFT can be edited; once ISSUED (posted) it is in the ledger and never edited again (void it, or record a payment). */
@Data
@Document("acc_bills")
public class AccBill {
    @Id private String id;
    private String organizationId;
    private String partyId;
    private String partyName;
    /** Null while a draft, so draft invoices never collide on the unique number index. */
    private Long number;
    private String label;
    /** The supplier's own invoice number, as printed on their bill. */
    private String supplierRef;
    private String issueDate;
    private String dueDate;
    private String memo;
    /** The document's currency. For a foreign bill this is that currency and every amount is in it. */
    private String currency;
    /** Foreign bills only: the workspace's own currency, the rate the bill was booked at, and the base value it carries in the ledger. */
    private String baseCurrency;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal exchangeRate;
    private String rateDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal baseTotal;
    private long baseTotalMinor;
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal subtotal = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxTotal = BigDecimal.ZERO;
    /** Gross: subtotal plus tax. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal total = BigDecimal.ZERO;
    /** Whole minor units (paise, cents): what the atomic payment reservation compares, so two payments can never exceed the total. */
    private long totalMinor;
    private long paidMinor;
    /** DRAFT, ISSUED or VOID. "Paid" is derived: ISSUED with nothing outstanding. */
    private String status = "DRAFT";
    private String entryId;
    private String voidEntryId;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;

    @Data
    public static class Line {
        private String description;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal quantity = BigDecimal.ONE;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal unitPrice = BigDecimal.ZERO;
        private String accountId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount = BigDecimal.ZERO;   // net, before tax
        private String taxCodeId;
        /** The rate and amount used when the line was saved, so a posted document never changes. */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxRate = BigDecimal.ZERO;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal taxAmount = BigDecimal.ZERO;
    }
}
