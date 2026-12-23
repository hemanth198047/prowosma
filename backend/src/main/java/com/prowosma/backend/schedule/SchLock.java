package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A five-minute block of one person's or one resource's time that is taken. The id is subject:minute, so two bookings can never claim the same block. */
@Data
@Document("sch_locks")
public class SchLock {
    @Id private String id;
    private String organizationId;
    private String bookingId;
}
