package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;

/** The unpaid days HR has confirmed for one person in one month after reviewing attendance. Payroll adds them to unpaid leave when it calculates that month. */
@Data
@Document("hr_attendance_lop")
public class HrAttendanceLop {
    /** organizationId:employeeId:month */
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String month;
    /** In steps of half a day. */
    private BigDecimal days;
    private String reason;
    /** What attendance suggested when HR confirmed. If it differs later (for example leave was approved for an absent day), the confirmation needs another look. */
    private BigDecimal suggestedWhenConfirmed;
    /** Unpaid leave days in the month when HR confirmed. Used for people with no shift, whose suggestion cannot notice leave approved later. */
    private BigDecimal unpaidLeaveWhenConfirmed;
    private String confirmedBy;
    private Instant confirmedAt;
}
