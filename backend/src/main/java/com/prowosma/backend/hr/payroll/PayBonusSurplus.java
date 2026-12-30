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

/**
 * PAY-025: the allocable surplus for one bonus period, built from the ledger rather than typed. Income and expense accounts of a CLOSED fiscal year are mapped in
 * (their balances are read, not entered), documented adjustments are added or deducted, and the statutory allocable percentage comes from a BONUS_SURPLUS rule on file.
 * It can be used by a bonus run only after two different people, one for finance and one chartered accountant, have signed it off.
 */
@Data
@Document("pay_bonus_surplus")
public class PayBonusSurplus {
    @Id private String id;
    private String organizationId;
    private String fromMonth;
    private String toMonth;
    private String status = "DRAFT";            // DRAFT, SIGNED_OFF, VOID
    private String currency;
    private List<Line> lines = new ArrayList<>();
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal profitFromAccounts = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal adjustmentsTotal = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal adjustedProfit = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal allocablePct;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal allocableSurplus;
    private List<Map<String, Object>> rules = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;
    private String financeSignedBy, financeSignedName; private Instant financeSignedAt;
    private String caSignedBy, caSignedName; private Instant caSignedAt;
    private String voidedBy; private Instant voidedAt;

    @Data
    public static class Line {
        private String kind;                    // ACCOUNT or ADJUSTMENT
        private String accountId, code, name, rootType;
        private String direction;               // ADD or DEDUCT
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
        private String reason, reference;
    }
}
