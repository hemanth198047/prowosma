package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A question or request an employee sends to HR (payroll query, letter request, policy question). Visible only to the person who asked and HR. */
@Data
@Document("hr_helpdesk")
public class HrHelpdeskTicket {
    @Id private String id;
    private String organizationId;
    private String raisedById;
    /** PAYROLL, LEAVE, BENEFITS, POLICY, LETTER, OTHER. */
    private String category;
    private String subject;
    /** OPEN (waiting for HR), ANSWERED (waiting for the employee), CLOSED. */
    private String status = "OPEN";
    /** The HR person looking after it (an email), or null. */
    private String assigneeEmail;
    /** When HR should first reply, from the workspace's response target for the category; null when none is set. */
    private Instant dueAt;
    private Instant firstResponseAt;
    private List<Message> messages = new ArrayList<>();
    /** Files either side added to the ticket (at most 5). The stored name never leaves the server. */
    private List<Attachment> attachments = new ArrayList<>();
    private Instant createdAt;
    private Instant updatedAt;

    @Data
    public static class Attachment { private String id; private String by; private boolean fromHr; private String name; private String contentType; private long size; private String storedName; private Instant at; }

    @Data
    public static class Message { private String by; private boolean fromHr; private String text; private Instant at; }
}
