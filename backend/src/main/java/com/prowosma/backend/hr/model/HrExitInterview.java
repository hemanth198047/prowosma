package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** What a leaver told HR when they left. One per person, visible only to HR administrators. */
@Data
@Document("hr_exit_interviews")
public class HrExitInterview {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String conductedOn;
    private String interviewer;
    /** BETTER_PAY, CAREER_GROWTH, MANAGER, WORK_CULTURE, RELOCATION, PERSONAL, HEALTH, RETIREMENT, OTHER. */
    private String primaryReason;
    /** YES, NO or MAYBE. */
    private String wouldRecommend;
    private String wouldReturn;
    private String whatWorked;
    private String whatToImprove;
    private String updatedBy;
    private Instant createdAt;
    private Instant updatedAt;
}
