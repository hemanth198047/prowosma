package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;

/** The mark that a ledger line has been reconciled. A unique index on (organization, entry, line) means two reconciliations can never clear the same line. */
@Data
@Document("acc_cleared_lines")
public class AccClearedLine {
    @Id private String id;
    private String organizationId;
    private String accountId;
    private String entryId;
    private int lineIndex;
    private String reconciliationId;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
}
