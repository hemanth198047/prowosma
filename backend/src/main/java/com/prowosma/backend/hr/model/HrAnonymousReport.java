package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A report made without a name. Nothing here says who filed it: no employee id, no email, no exact time (only the day), and the follow-up code is kept as a hash.
 * Do not add a field that identifies, or could help to identify, the person who filed it.
 */
@Data
@Document("hr_anonymous_reports")
public class HrAnonymousReport {
    @Id private String id;
    private String organizationId;
    /** SHA-256 of the follow-up code; the code itself is shown once and never stored. */
    private String codeHash;
    private String category;
    private String subject;
    private String description;
    /** OPEN, INVESTIGATING, RESOLVED or CLOSED. */
    private String status = "OPEN";
    private String resolution;
    private java.util.List<Message> thread = new java.util.ArrayList<>();
    /** What HR did and who did it. Shown to HR only; says nothing about the reporter. */
    private java.util.List<Action> actions = new java.util.ArrayList<>();
    /** Dates only, so a report can't be matched to a moment in an access log. */
    private String filedOn;
    private String updatedOn;

    @Data
    public static class Action { private String by; private String what; private java.time.Instant at; }

    @Data
    public static class Message { private String from; private String text; private String on; }
}
