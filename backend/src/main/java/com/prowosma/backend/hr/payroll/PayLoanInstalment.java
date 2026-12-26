package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** One monthly repayment. Id: loanId:YYYY-MM. PENDING until the payroll run for its month is approved, then DEDUCTED. */
@Data
@Document("pay_loan_instalments")
public class PayLoanInstalment {
    @Id private String id;
    private String organizationId;
    private String loanId;
    private String employeeId;
    private String month;
    private int seq;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    /** Principal and interest inside the amount. Null on loans made before interest existed: the whole amount is principal. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal principalPart;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal interestPart;
    /** PENDING, DEDUCTED, DEFERRED or CANCELLED. */
    private String status = "PENDING";
    private String runId;
    /** Set when a final settlement cancelled this instalment, so undoing the settlement can bring it back. */
    private String settlementId;
    private Instant changedAt;
}
