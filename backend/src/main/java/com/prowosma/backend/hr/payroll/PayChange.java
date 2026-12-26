package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

/** A proposed pay version waiting for a second payroll administrator. Applying it adds the normal append-only pay version. */
@Data
@Document("pay_changes")
public class PayChange {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String effectiveMonth;
    /** The pay version as proposed: monthlyBasic, items and note. */
    private Map<String, Object> body;
    /** PENDING, APPLIED, REJECTED or WITHDRAWN. */
    private String status = "PENDING";
    private String source = "SINGLE";
    private String proposedBy;
    private Instant proposedAt;
    private String decidedBy;
    private Instant decidedAt;
    private String decisionNote;
}
