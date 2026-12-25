package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** An employee survey (engagement, pulse, eNPS). Questions are fixed once it is published. */
@Data
@Document("hr_surveys")
public class HrSurvey {
    @Id private String id;
    private String organizationId;
    private String title;
    private String description;
    /** When true, answers are stored without who gave them. */
    private boolean anonymous = true;
    /** ALL or DEPARTMENT. */
    private String audience = "ALL";
    private String departmentId;
    private String opensOn;
    private String closesOn;
    /** DRAFT, OPEN or CLOSED. */
    private String status = "DRAFT";
    private List<Question> questions = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;
    private Instant closedAt;

    @Data public static class Question {
        private String id;
        private String text;
        /** RATING (1 to 5), NPS (0 to 10), YESNO, CHOICE, TEXT */
        private String type;
        private boolean required = true;
        private List<String> options = new ArrayList<>();
    }
}
