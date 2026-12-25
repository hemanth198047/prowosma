package com.prowosma.backend.timeplan;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A person's own focus session. Only that person (and nobody else, managers included) can see it. */
@Data
@Document("time_focus")
public class FocusSession {
    @Id private String id;
    private String organizationId;
    private String email;
    private String goal;
    private int plannedMin;
    private String taskId;
    /** ACTIVE or DONE. */
    private String status = "ACTIVE";
    private Instant startedAt;
    private Instant endedAt;
    private int actualMin;
    /** Set when the session was recorded as time on the task. */
    private String timeLogId;
}
