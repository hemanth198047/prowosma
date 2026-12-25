package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** An appointment with a host, or a reservation of a room or equipment. */
@Data
@Document("sch_bookings")
public class SchBooking {
    @Id private String id;
    private String organizationId;
    /** APPOINTMENT or RESERVATION. */
    private String kind;
    /** The host's email, or the resource id. */
    private String subject;
    private String typeId;
    private Instant start;
    private Instant end;
    /** CONFIRMED or CANCELLED. */
    private String status = "CONFIRMED";
    private String inviteeName;
    private String inviteeEmail;
    private String note;
    private String reservedBy;
    private String cancelTokenHash;
    /** Set on every booking made by one repeating request. */
    private String seriesId;
    private String cancelledBy;
    private String cancelReason;
    private Instant createdAt;
}
