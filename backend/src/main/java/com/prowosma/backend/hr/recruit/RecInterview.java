package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_interviews")
public class RecInterview {
    @Id private String id;
    private String organizationId;
    private String applicationId;
    private String round;
    private java.time.Instant scheduledAt;
    private int durationMinutes = 60;
    private String modeOrLink;
    private java.util.List<String> panel = new java.util.ArrayList<>();
    /** SCHEDULED, COMPLETED or CANCELLED. */
    private String status = "SCHEDULED";
    private String scheduledBy;
}
