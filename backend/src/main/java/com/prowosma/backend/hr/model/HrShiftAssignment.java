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
    /** A single shift, or null when the person follows a rotation. */
    private String shiftId;
    private String rotationId;
    private String effectiveFrom;
    private String by;
    private java.time.Instant at;
}
