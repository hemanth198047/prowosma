package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * A pay calendar other than the workspace default (the default is the pay day settings in PaySettings and runs monthly).
 * MONTHLY: one run per calendar month, with its own pay day, next-month setting and input cut-off day.
 * WEEKLY (7 days) or FORTNIGHTLY (14 days): periods count from anchorDate; payDay is how many days after the period ends the pay is paid (0-14).
 * Id: org:cal:code. The code is what run keys carry (code~periodStart).
 */
@Data
@Document("pay_calendars")
public class PayCalendar {
    @Id private String id;
    private String organizationId;
    private String code;
    private String name;
    /** MONTHLY, WEEKLY or FORTNIGHTLY. Never changed once a run exists. */
    private String frequency;
    /** First day of any one period, for WEEKLY and FORTNIGHTLY. Never changed once a run exists. */
    private String anchorDate;
    /** MONTHLY: day of the month paid (0 = last day). WEEKLY and FORTNIGHTLY: days after the period ends. */
    private int payDay;
    private boolean paidInNextMonth;
    /** Day (1-28) after which inputs for a month are closed to everyone but a workspace administrator. 0 = none. */
    private int inputCutoffDay;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
}
