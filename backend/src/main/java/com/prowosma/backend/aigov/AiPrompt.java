package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A workspace's extra instructions for one AI feature, kept in numbered versions. Only an approved active version is ever sent to the model. */
@Data
@Document("ai_prompts")
public class AiPrompt {
    @Id private String id;
    private String organizationId;
    /** The feature the instructions apply to, e.g. meeting_intelligence. */
    private String feature;
    private String name;
    private int activeVersion = 0;
    private List<Version> versions = new ArrayList<>();
    private Instant createdAt;

    @Data public static class Version {
        private int number;
        private String text;
        private String note;
        private String createdBy;
        private Instant createdAt;
        /** DRAFT, APPROVED or RETIRED. */
        private String status = "DRAFT";
        private String approvedBy;
        private Instant approvedAt;
    }
}
