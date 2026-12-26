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
    private String confirmedBy;
    private Instant confirmedAt;
}
