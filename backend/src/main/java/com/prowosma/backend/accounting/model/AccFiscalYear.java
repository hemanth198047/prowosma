package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A fiscal year: the dates entries may be posted to. Dates are ISO strings (yyyy-MM-dd) so they never depend on a server time zone. */
@Data
@Document("acc_fiscal_years")
public class AccFiscalYear {
    @Id private String id;
    private String organizationId;
    private String name;
    private String startDate;
    private String endDate;
    /** OPEN or CLOSED. */
    private String status = "OPEN";
    /** Set when the year was closed by a closing entry (income and expense moved to equity). */
    private String closingEntryId;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;
}
