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
    /** A short label HR chooses, such as Conduct or Safety, so people can filter. */
    private String category;
    /** Several audience conditions. Empty means the single scope above applies. */
    private java.util.List<Rule> rules = new java.util.ArrayList<>();
    /** ALL: a person must satisfy every rule. ANY: one rule is enough. */
    private String match = "ALL";

    @Data
    public static class Rule {
        private String scope;
        private String value;
    }
}
