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
    /** Last month the rule applies (YYYY-MM-01), or null while it is still in force. Set when the rule is added, never edited, so a superseded number can not apply to later months. */
    private String effectiveTo;
    /** MANUAL, or CATALOGUE:key when adopted from the packaged catalogue. */
    private String origin;
    private Map<String, String> parameters = new LinkedHashMap<>();
    private String sourceTitle;
    private String sourceUrl;
    private String verifiedOn;
    private String verifiedBy;
    private Instant createdAt;
}
