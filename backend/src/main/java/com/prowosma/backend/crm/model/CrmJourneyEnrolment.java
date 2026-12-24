package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** One person's place in one journey. The unique (journey, record) pair means a person can't be enrolled twice. */
@Data
@Document("crm_journey_enrolments")
@CompoundIndex(name = "journey_record", def = "{'organizationId':1,'journeyId':1,'recordId':1}", unique = true)
@CompoundIndex(name = "due", def = "{'organizationId':1,'status':1,'nextRunAt':1}")
public class CrmJourneyEnrolment {
    @Id private String id;
    private String organizationId;
    private String journeyId;
    /** LEAD | CONTACT */
    private String recordType;
    private String recordId;
    /** Index of the next step to run. */
    private int step;
    private Instant nextRunAt;
    /** ACTIVE | DONE | EXITED */
    private String status = "ACTIVE";
    private String exitReason;
    private List<String> log = new ArrayList<>();
    private Instant enrolledAt;
}
