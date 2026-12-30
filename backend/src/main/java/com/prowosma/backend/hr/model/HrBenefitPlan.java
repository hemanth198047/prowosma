package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A benefit the company offers (health or life insurance, meal card, wellness and so on). */
@Data
@Document("hr_benefit_plans")
public class HrBenefitPlan {
    @Id private String id;
    private String organizationId;
    private String name;
    /** HEALTH_INSURANCE, LIFE_INSURANCE, ACCIDENT_INSURANCE, MEAL, TRANSPORT, WELLNESS, OTHER */
    private String type;
    private String provider;
    private String policyNumber;
    private String description;
    private String currency = "INR";
    private BigDecimal coverageAmount;
    /** Monthly cost per enrolled person, informational: payroll does not read these. */
    private BigDecimal employeeMonthlyCost = BigDecimal.ZERO;
    private BigDecimal employerMonthlyCost = BigDecimal.ZERO;
    /** Empty means every type. */
    private List<String> eligibleEmploymentTypes = new ArrayList<>();
    private int minServiceMonths;
    private boolean allowDependants;
    private int maxDependants;
    /** Employees may enrol themselves only while today is inside this window (HR can enrol at any time). */
    private String enrolFrom;
    private String enrolTo;
    private String policyStart;
    private String renewalDate;
    /** DAYS (default): charged by the days covered and employed in the month. FULL_PERIOD or FIRST_DAY_ONLY are explicit exceptions and need prorationReason. */
    private String prorationMode = "DAYS";
    private String prorationReason;
    private boolean active = true;
    private Instant createdAt;
    private Instant updatedAt;
}
