package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** One day's overtime asked for, backed by attendance (or, for someone with no shift, by an exception), approved by a supervisor, then paid or taken as compensatory leave. */
@Data
@Document("pay_overtime_requests")
public class PayOvertimeRequest {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String date;
    /** WORKDAY (beyond the shift) or REST_DAY (holiday or day off). */
    private String kind;
    /** SHIFT (attendance against the person's shift) or NO_SHIFT_EXCEPTION. */
    private String basis;
    private String shiftName;
    private long workedMinutes;
    private long scheduledMinutes;
    private long breakMinutes;
    /** After the unpaid break and the daily minimum, before rounding. */
    private long eligibleMinutes;
    /** What is asked for and, once approved, paid: rounded, within the caps. */
    private long requestedMinutes;
    private long overCapMinutes;
    private boolean exceedsCompanyCap;
    private String capExceptionReason;
    private String exceptionReason;
    private String note;
    /** PAY or COMP_LEAVE: never both. */
    private String settleAs;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal multiplier;
    private String ruleId;
    private String evidenceHash;
    private String status;
    private String approvalId;
    private String decidedNote;
    private String requestedBy;
    private Instant createdAt;
    /** Held only while the request is live: one live request per person and day. */
    @Indexed(unique = true, sparse = true) private String slotKey;
    private String adjustmentId;
    private String payoutMonth;
    private long compHalves;
    private String settlementError;
    private String reversalReason;
    private String reversedBy;
    private String reversalMonth;
}
