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

/** The full and final settlement of one leaver. Id = org:employeeId, so it can be done only once. It adds one-offs to a payroll month; it pays nothing itself. */
@Data
@Document("pay_settlements")
public class PaySettlement {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String targetMonth;
    /** APPLYING while it is being written, then APPLIED. */
    private String status = "APPLYING";
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal encashmentAmount = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal loanRecovered = BigDecimal.ZERO;
    /** Notice pay paid in lieu, or notice not served and recovered, in days (never both), with the amount at the settlement's day rate. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal noticePayDays = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal noticeRecoveryDays = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal noticeAmount = BigDecimal.ZERO;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal bonusAmount = BigDecimal.ZERO;
    private boolean bonusTaxable = true;
    /** Gratuity worked out from the GRATUITY rule on file when the settlement was made (zero when not asked for). */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal gratuityAmount = BigDecimal.ZERO;
    private boolean gratuityTaxable = true;
    private List<Encashment> encashments = new ArrayList<>();
    private String acknowledgedBy;
    /** True when the leaver recorded it from their own sign-in; false when an administrator recorded it for them. */
    private boolean acknowledgedByEmployee;
    private Instant acknowledgedAt;
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Encashment {
        private String typeId;
        private String type;
        private long halves;
        private int year;
    }
}
