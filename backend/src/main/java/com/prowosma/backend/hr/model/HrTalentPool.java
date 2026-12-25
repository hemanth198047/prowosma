package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A named group of people HR is keeping an eye on (for example "High potential", "Future managers"). HR-only and never shown to the people in it. */
@Data
@Document("hr_talent_pools")
public class HrTalentPool {
    @Id private String id;
    private String organizationId;
    private String name;
    private String description;
    private List<Member> members = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Member {
        private String employeeId;
        private String note;
        private String addedBy;
        private Instant addedAt;
    }
}
