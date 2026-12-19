package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_announcements")
public class HrAnnouncement {
    @Id private String id;
    private String organizationId;
    /** ANNOUNCEMENT, or POLICY (which people acknowledge). */
    private String kind = "ANNOUNCEMENT";
    private String title;
    private String body;
    /** Who sees it: ALL, or DEPARTMENT, LOCATION, EMPLOYMENT_TYPE with scopeValue the matching id or value. */
    private String scope = "ALL";
    private String scopeValue;
    private int version = 1;
    private boolean archived;
    private String createdBy;
    private java.time.Instant createdAt;
}
