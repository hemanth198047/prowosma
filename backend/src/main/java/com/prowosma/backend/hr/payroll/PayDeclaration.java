package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** An employee's own declaration (investment, rent, other tax-relevant item) for a financial year. Captured and verified here; nothing in payroll calculation reads it yet. */
@Data
@Document("pay_declarations")
public class PayDeclaration {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String employeeEmail;
    private String yearLabel;
    private String category;
    private String note;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal declaredAmount;
    /** SUBMITTED, VERIFIED, REJECTED or CANCELLED. */
    private String status = "SUBMITTED";
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal verifiedAmount;
    private String decidedBy;
    private String decisionNote;
    private Instant createdAt;
    private Instant decidedAt;
    /** Proof documents (up to 5), added by the person while the declaration waits for a decision. */
    private java.util.List<PayClaim.Receipt> proofs = new java.util.ArrayList<>();
}
