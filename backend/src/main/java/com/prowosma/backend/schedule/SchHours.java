package com.prowosma.backend.schedule;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** A person's working hours in their own time zone, and days they are off. The id is workspace:person. */
@Data
@Document("sch_hours")
public class SchHours {
    @Id private String id;
    private String organizationId;
    private String email;
    private String timezone = "UTC";
    private List<Window> weekly = new ArrayList<>();
    /** yyyy-MM-dd days with no availability. */
    private List<String> daysOff = new ArrayList<>();

    @Data
    public static class Window {
        /** 1 = Monday ... 7 = Sunday. */
        private int day;
        private String start; // HH:mm
        private String end;
    }
}
