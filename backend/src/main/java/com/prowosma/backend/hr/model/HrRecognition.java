package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_recognitions")
public class HrRecognition {
    @Id private String id;
    private String organizationId;
    private String fromId;
    private String toId;
    private String badge;
    private String message;
    private java.time.Instant at;
}
