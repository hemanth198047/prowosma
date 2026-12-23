package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document("ai_feedback")
public class AiFeedback {
    @Id private String id;
    private String organizationId;
    private String feature;
    /** UP or DOWN. */
    private String rating;
    private String comment;
    private String by;
    private Instant at;
}
