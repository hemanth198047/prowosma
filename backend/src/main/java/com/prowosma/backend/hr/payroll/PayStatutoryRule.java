package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A statutory rule held as data: what it is, where it applies, from when, its numbers, and the official source it was checked against and the day it was checked.
 * Append-only. A rule with no source or verification date can't be saved, and a calculation that needs a rule that doesn't exist refuses to run instead of guessing.
 */
@Data
@Document("pay_statutory_rules")
public class PayStatutoryRule {
    @Id private String id;
    private String organizationId;
    private String kind;
    private String jurisdiction;
    private String effectiveFrom;
    private Map<String, String> parameters = new LinkedHashMap<>();
    private String sourceTitle;
    private String sourceUrl;
    private String verifiedOn;
    private String verifiedBy;
    private Instant createdAt;
}
