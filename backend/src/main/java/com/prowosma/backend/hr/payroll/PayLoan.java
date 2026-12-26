package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A salary advance or loan recovered through payroll in equal monthly instalments, interest-free. Paying the money out is an accounting step outside payroll. */
@Data
@Document("pay_loans")
public class PayLoan {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** ADVANCE or LOAN. */
    private String kind;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal principal;
    private int count;
    private String firstMonth;
    private String lastMonth;
    /** ACTIVE, CLOSED or CANCELLED. */
    private String status = "ACTIVE";
    private String note;
    /** Set when a final settlement closed this loan, so undoing the settlement can reopen it. */
    private String closedBySettlementId;
    private String createdBy;
    private Instant createdAt;
}
