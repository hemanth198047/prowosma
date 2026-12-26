package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * An employee record. Never returned as-is: every response is built by {@code HrViews} for the viewer's tier.
 * Directory tier: names, number, work email, department, designation, manager, status, type, location, join date.
 * Personal tier: date of birth, personal phone, address, emergency contact. Restricted tier: national id.
 */
@Data
@Document("hr_employees")
public class HrEmployee {
    @Id private String id;
    private String organizationId;
    private String employeeNumber;
    private String workEmail;
    private String firstName;
    private String lastName;
    private String departmentId;
    private String designationId;
    private String managerId;
    /** FULL_TIME, PART_TIME, CONTRACT or INTERN. */
    private String employmentType = "FULL_TIME";
    /** PROBATION, ACTIVE or TERMINATED. */
    private String status = "ACTIVE";
    private String location;
    /** Country the person works in, as typed by HR (for example India). Used to aim policies at a country. */
    private String country;
    private String joinDate;
    private String probationEndDate;
    private String confirmedOn;
    private String exitDate;
    private String exitReason;
    /** The disciplinary record named as a ground for leaving, if any. */
    private String exitDisciplinaryId;
    /** Who the person reported to when they left (managerId is cleared on exit). Empty for people who left before this was recorded. */
    private String exitManagerId;
    /** The workspace member this person logs in as, when they have a login (matched by work email). */
    private String teamMemberId;

    private String dateOfBirth;
    private String personalPhone;
    private String address;
    private String emergencyContactName;
    private String emergencyContactPhone;
    private String nationalId;

    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;
}
