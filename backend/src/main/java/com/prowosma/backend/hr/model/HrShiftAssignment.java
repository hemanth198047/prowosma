package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_shift_assignments")
public class HrShiftAssignment {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String shiftId;
    private String effectiveFrom;
    private String by;
    private java.time.Instant at;
}
