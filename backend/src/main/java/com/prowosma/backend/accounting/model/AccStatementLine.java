package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

/** One line of a bank statement file imported for a bank account. It is a reference to match against the ledger, never an entry: importing posts nothing. */
@Data
@Document("acc_statement_lines")
public class AccStatementLine {
    @Id private String id;
    private String organizationId;
    private String accountId;
    private String date;
    private String description;
    /** Positive = money into the account, negative = money out. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private String importedBy;
    private java.time.Instant importedAt;
}
