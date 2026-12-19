package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_acknowledgments")
public class HrAcknowledgment {
    @Id private String id;
    private String organizationId;
    private String announcementId;
    private int version;
    private String employeeId;
    private java.time.Instant at;
}
