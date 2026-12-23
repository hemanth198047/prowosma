package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** Something people can book: a length, who hosts it, and how far ahead. Opened to the public through its publicId. */
@Data
@Document("sch_types")
public class SchType {
    @Id private String id;
    private String organizationId;
    private String publicId;
    private String name;
    private String description;
    private int durationMin = 30;
    /** Time kept free after each booking. */
    private int bufferMin = 0;
    private int minNoticeHours = 4;
    private int maxDaysAhead = 30;
    /** With more than one host, each booking goes to the free host with the fewest upcoming bookings. */
    private List<String> hosts = new ArrayList<>();
    private boolean active = true;
    private String createdBy;
}
