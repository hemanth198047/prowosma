package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.LinkedHashMap;
import java.util.Map;

/** A report section plus the filters someone chose, so it can be opened again. Private to its creator unless shared with the workspace. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_saved_reports")
public class CrmSavedReport extends CrmBase {
    private String name;
    /** pipeline | forecast | winLoss | leadSources | tickets | renewals */
    private String section;
    /** Allowed keys: owner (email), from, to (YYYY-MM-DD). */
    private Map<String, String> filters = new LinkedHashMap<>();
    private boolean shared;
    /** null (not scheduled), DAILY, WEEKLY or MONTHLY. When set, the report is e-mailed to its owner, run with the owner's own access. */
    private String schedule;
    private java.time.Instant lastSentAt;
    /** Other workspace members who also get a scheduled report (at most 10). Each gets it run with their own access; someone without access, or who has left, gets nothing. */
    private java.util.List<String> recipients = new java.util.ArrayList<>();
    /** People already sent this round's report; cleared when everyone has had it, so a failed send is retried for that person only. */
    private java.util.List<String> deliveredThisRound = new java.util.ArrayList<>();
}
