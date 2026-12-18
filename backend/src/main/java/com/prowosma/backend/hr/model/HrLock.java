package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A short lease that serializes changes to one workspace's reporting hierarchy, so two simultaneous edits can't together create a loop. */
@Data
@Document("hr_locks")
public class HrLock {
    @Id private String id;
    private String organizationId;
    private String owner;
    private long untilMs;
}
