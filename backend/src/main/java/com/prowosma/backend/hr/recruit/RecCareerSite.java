package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One document per organisation (id = organisation id): whether the public careers page is on, and its private link key. */
@Data
@Document("rec_career_sites")
public class RecCareerSite {
    @Id private String id;
    private boolean enabled;
    private String key;
    private String companyName;
    private String intro;
    /** One transactional acknowledgement e-mail per application. On unless an administrator turns it off. */
    private boolean acknowledge = true;
    /** What applicants are told about how their details are used. A short default is used when empty. */
    private String privacyNotice;
    private java.time.Instant updatedAt;
}
