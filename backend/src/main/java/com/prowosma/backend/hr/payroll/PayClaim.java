package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** An expense claim by an employee, paid back through payroll once approved. It is not salary: percentage deductions never apply to it. */
@Data
@Document("pay_claims")
public class PayClaim {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String employeeEmail;
    private String category;
    private String categoryId;
    /** Copied from the category when approved: whether the reimbursement counts toward tax. */
    private boolean taxable;
    private java.util.List<Receipt> receipts = new java.util.ArrayList<>();
    private String description;
    private String expenseDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    /** SUBMITTED, APPROVED (queued for a payroll month), PAID, REJECTED or CANCELLED. */
    private String status = "SUBMITTED";
    private String targetMonth;
    private String adjustmentId;
    private String decidedBy;
    private String decisionNote;
    private Instant createdAt;
    private Instant decidedAt;

    @Data
    public static class Receipt { private String id; private String name; private String contentType; private long size; private String storedName; private String by; private Instant at; }
}
