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

/** One completed bank reconciliation: the ledger lines that were ticked off against a statement whose closing balance they explain exactly. */
@Data
@Document("acc_reconciliations")
public class AccReconciliation {
    @Id private String id;
    private String organizationId;
    private String accountId;
    private String accountCode;
    private String accountName;
    private String statementDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal statementBalance;
    /** Everything cleared by earlier reconciliations of this account. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal openingBalance;
    /** Net of the lines cleared in this one (debits minus credits). */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal clearedTotal;
    private List<Item> items = new ArrayList<>();
    private String status = "COMPLETED";   // COMPLETED | UNDONE
    private String createdBy;
    private Instant createdAt;
    private String undoneBy;
    private Instant undoneAt;

    @Data
    public static class Item {
        private String entryId;
        private int lineIndex;
        private String entryLabel;
        private String date;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    }
}
