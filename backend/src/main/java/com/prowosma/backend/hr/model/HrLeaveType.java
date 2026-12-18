package com.prowosma.backend.hr.model;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Leave amounts are stored in half-days (an integer) so they are exact and can be changed with an atomic conditional update. */
@Data
@Document("hr_leave_types")
public class HrLeaveType {
    @Id private String id;
    private String organizationId;
    private String name;
    private String code; // short label, e.g. AL
    private int daysPerYearHalves;
    private boolean paid = true;
    private boolean active = true;
}
