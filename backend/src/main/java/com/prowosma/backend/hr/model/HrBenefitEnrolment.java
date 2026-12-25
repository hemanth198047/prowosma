package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** One person's cover under one plan. Dependants are visible only to the employee and HR. */
@Data
@Document("hr_benefit_enrolments")
public class HrBenefitEnrolment {
    @Id private String id;
    private String organizationId;
    private String planId;
    private String employeeId;
    /** ACTIVE or ENDED. */
    private String status = "ACTIVE";
    private String startDate;
    private String endDate;
    private List<Dependant> dependants = new ArrayList<>();
    private String enrolledBy;
    private String endedBy;
    private Instant createdAt;

    @Data public static class Dependant { private String name; private String relationship; private String dateOfBirth; }
}
