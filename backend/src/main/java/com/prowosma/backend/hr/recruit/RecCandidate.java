package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_candidates")
public class RecCandidate {
    @Id private String id;
    private String organizationId;
    private String firstName;
    private String lastName;
    private String email;
    private String phone;
    /** DIRECT, REFERRAL, AGENCY or OTHER. */
    private String source = "DIRECT";
    private String referrerId;
    private String agency;
    private java.util.List<String> tags = new java.util.ArrayList<>();
    private String notes;
    private boolean talentPool;
    private java.time.Instant createdAt;
}
