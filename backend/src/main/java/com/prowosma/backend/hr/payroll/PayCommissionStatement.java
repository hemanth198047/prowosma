package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One person's commission for one plan and period, with the sources and the plan frozen as they were worked out. Unique per plan, person and period. */
@Data
@Document("pay_commission_statements")
public class PayCommissionStatement {
    @Id private String id;
    private String organizationId;
    private String planId;
    private String planName;
    private String employeeId;
    /** yyyy-MM for a monthly plan, yyyy-Qn for a quarterly one. */
    private String period;
    private String periodStart;
    private String periodEnd;
    /** DRAFT, PENDING_APPROVAL, APPROVED, REVERSAL_REQUESTED, REVERSED, REJECTED, STALE, CANCELLED. */
    private String status = "DRAFT";
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal netSales = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal carryIn = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal eligible = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal carryOut = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal commission = BigDecimal.ZERO;
    /** How the commission was worked out, one text line per step. */
    private List<String> workings = new ArrayList<>();
    private Map<String, Object> planSnapshot;
    private String sourceHash;
    private String preparedBy;
    private Instant preparedAt;
    private String approvalId;
    private String payoutMonth;
    private String payoutKey;
    private String payoutError;
    private String decidedNote;
    private String reversalRequestedBy;
    private String reversalReason;
    private String reversedBy;
    private Instant reversedAt;
    private String reversalMonth;

    @Data public static class Line {
        /** RECEIPT or CREDIT_NOTE. */
        private String type;
        private String documentId;
        private String documentLabel;
        private String invoiceId;
        private String invoiceLabel;
        private String creditId;
        private String date;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal splitPercent;
        /** Net of tax, in payroll currency, after the split. Negative for a credit note. */
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    }
}
