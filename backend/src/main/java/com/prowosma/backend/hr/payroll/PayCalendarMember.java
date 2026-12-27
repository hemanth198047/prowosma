package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** From effectiveFrom, this person is paid on this calendar (null calendarId = the workspace default). Never edited; a later row replaces it. Id: org:employee:effectiveFrom. */
@Data
@Document("pay_calendar_members")
@CompoundIndex(name = "org_emp_from", def = "{'organizationId':1,'employeeId':1,'effectiveFrom':1}")
public class PayCalendarMember {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String calendarId;
    private String effectiveFrom;
    private String createdBy;
    private Instant createdAt;
}
