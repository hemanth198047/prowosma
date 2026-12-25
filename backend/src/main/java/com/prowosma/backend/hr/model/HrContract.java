package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** The terms a person works under for a period. An amendment or renewal adds a new record and supersedes the current one; nothing is overwritten or deleted. */
@Data
@Document("hr_contracts")
public class HrContract {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** PERMANENT, FIXED_TERM, CONTRACTOR or INTERN. */
    private String type;
    private String startDate;
    /** Required for everything except PERMANENT. */
    private String endDate;
    private int noticeDays;
    private int weeklyHours;
    private String jobTitle;
    /** Optional link to a CONTRACT or OFFER_LETTER document of the same person. */
    private String documentId;
    /** Why this replaces the previous one (required for every contract after the first). */
    private String reason;
    /** ACTIVE or SUPERSEDED. */
    private String status = "ACTIVE";
    private String supersededOn;
    private String supersededBy;
    private String createdBy;
    private Instant createdAt;
}
