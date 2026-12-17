package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A call, email, meeting, note, task or follow-up, attached to any number of records through {@code links}. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_activities")
public class CrmActivity extends CrmBase {
    /** CALL | EMAIL | MEETING | NOTE | TASK | FOLLOW_UP | MESSAGE | SYSTEM */
    private String type = "NOTE";
    private String subject;
    private String description;
    /** PLANNED | COMPLETED | CANCELLED */
    private String status = "COMPLETED";
    private Instant startAt;
    private Instant endAt;
    private Instant dueAt;
    private Instant completedAt;
    private Integer durationMinutes;
    /** INBOUND | OUTBOUND (calls, emails, messages) */
    private String direction;
    private String outcome;
    private List<String> participants = new ArrayList<>();
    /** "TYPE:id" strings, for example "DEAL:65f..." or "CONTACT:65e...". The timeline of a record is every activity that links to it. */
    private List<String> links = new ArrayList<>();
    private String visibility = "WORKSPACE";
    private String source = "MANUAL";
    /** Stops a retry or a re-sync from adding the same entry twice (unique per workspace when set). */
    private String idempotencyKey;
    private String meetingId;               // Prowosma meeting assistant meeting
    private String taskId;                  // Prowosma task, if one was created
    /** Id of the event this follow-up was added to in its owner's Google Calendar, set once so it is never added twice. */
    private String googleEventId;
}
