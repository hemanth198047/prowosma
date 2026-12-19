package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A one-off earning (bonus, incentive) or deduction for one person in one month. Never edited: it is voided and a new one is added. */
@Data
@Document("pay_adjustments")
public class PayAdjustment {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String month;
    /** EARNING or DEDUCTION. */
    private String kind;
    private String name;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private String note;
    /** Set on arrears: employee:revisedFrom:targetMonth, so the same arrears can't be applied twice. */
    private String arrearsKey;
    /** True for an expense reimbursement: paid out in full, outside gross for percentage deductions. */
    private boolean reimbursement;
    private boolean voided;
    private String voidedBy;
    private Instant voidedAt;
    private String createdBy;
    private Instant createdAt;
}
