package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A payroll administrator's approval of overtime that attendance showed for one person and month. Points at the one-off earning it created. */
@Data
@Document("hr_overtime_approvals")
public class HrOvertimeApproval {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String month;
    private long attendanceMinutes;
    private String workdayHours;
    private String restDayHours;
    /** The one-off earnings created: one for working-day overtime, one for rest-day time. */
    private java.util.List<String> adjustmentIds = new java.util.ArrayList<>();
    private String approvedBy;
    private java.time.Instant approvedAt;
}
