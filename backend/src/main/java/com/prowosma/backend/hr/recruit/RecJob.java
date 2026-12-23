package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_jobs")
public class RecJob {
    @Id private String id;
    private String organizationId;
    private String requisitionId;
    private String title;
    private String description;
    private String location;
    private String employmentType = "FULL_TIME";
    /** OPEN or CLOSED. */
    private String status = "OPEN";
    private java.time.Instant createdAt;
}
