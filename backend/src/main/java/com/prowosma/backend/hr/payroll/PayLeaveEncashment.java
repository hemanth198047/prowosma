package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A request to be paid for unused leave while still employed. Days leave the balance and the money lands on one payroll month as a one-off earning when HR approves. */
@Data
@Document("pay_leave_encashments")
public class PayLeaveEncashment {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String employeeEmail;
    private String typeId;
    private String type;
    private int year;
    private long halves;
    /** SUBMITTED, APPROVED, REJECTED, CANCELLED or REVERSED. */
    private String status = "SUBMITTED";
    private String targetMonth;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private String adjustmentId;
    private String note;
    private String decisionNote;
    private String decidedBy;
    private Instant decidedAt;
    private Instant createdAt;
}
