package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_grievances")
public class HrGrievance {
    @Id private String id;
    private String organizationId;
    private String raisedById;
    private String category;
    private String subject;
    private String description;
    /** OPEN, INVESTIGATING, RESOLVED or CLOSED. */
    private String status = "OPEN";
    private String resolution;
    private String assignedTo;
    private java.util.List<Note> notes = new java.util.ArrayList<>();
    private java.time.Instant createdAt;
    private java.time.Instant updatedAt;

    @Data
    public static class Note { private String by; private String text; private java.time.Instant at; }
}
