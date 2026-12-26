package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Document("acc_settings")
public class AccSettings {
    @Id private String id;
    private String organizationId;
    /** The currency every entry is posted in until multi-currency accounting exists. Fixed once the first entry is posted. */
    private String baseCurrency = "INR";
    /** Entries dated on or before this day can't be posted (ISO yyyy-MM-dd), or null. */
    private String periodLockDate;
    /** When false (the default) the person who submitted a draft journal can't be the one who approves it. */
    private boolean selfApproval = false;
    /** The control account that invoices debit and receipts credit. Fixed once the first invoice is issued. */
    private String receivablesAccountId;
    /** The control account that bills credit and payments debit. Fixed once the first bill is posted. */
    private String payablesAccountId;
    /** The asset accounts that count as cash for the cash flow statement (bank accounts, cash in hand). */
    private java.util.List<String> cashAccountIds = new java.util.ArrayList<>();
    /** Per-account choice of cash flow section (OPERATING, INVESTING, FINANCING) that overrides the classification by account type. */
    private java.util.Map<String, String> cashFlowClasses = new java.util.HashMap<>();
    private String updatedBy;
    private Instant updatedAt;
    @Version private Long version;
}
