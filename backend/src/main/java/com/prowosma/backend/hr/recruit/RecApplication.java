package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_applications")
public class RecApplication {
    @Id private String id;
    private String organizationId;
    private String candidateId;
    private String jobId;
    /** APPLIED, SCREEN, INTERVIEW, OFFER, HIRED, REJECTED or WITHDRAWN. */
    private String stage = "APPLIED";
    private String decisionReason;
    /** Shown to the applicant in the acknowledgement so they can quote it. */
    private String trackingRef;
    private java.util.List<Move> history = new java.util.ArrayList<>();
    private java.time.Instant createdAt;
    private java.time.Instant hiredAt;

    @Data
    public static class Move { private String from; private String to; private String by; private String note; private java.time.Instant at; }
}
