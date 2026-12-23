package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_scorecards")
public class RecScorecard {
    @Id private String id;
    private String organizationId;
    private String interviewId;
    private String applicationId;
    private String interviewerId;
    private int rating;
    /** STRONG_YES, YES, NO or STRONG_NO. A recommendation, never a decision. */
    private String recommendation;
    private String comments;
    private java.time.Instant at;
}
