package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("sch_resources")
public class SchResource {
    @Id private String id;
    private String organizationId;
    private String name;
    /** ROOM or EQUIPMENT. */
    private String kind = "ROOM";
    private Integer capacity;
    private boolean active = true;
}
