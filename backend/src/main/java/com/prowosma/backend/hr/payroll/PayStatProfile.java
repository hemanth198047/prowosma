package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;

/** An employee's statutory set-up: which schemes they are in, their professional-tax state and tax regime. Id: org:employeeId. Numbers like PAN are not stored here. */
@Data
@Document("pay_stat_profiles")
public class PayStatProfile {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private boolean epfMember;
    private boolean esiMember;
    /** Professional tax jurisdiction such as IN-MH, or null when none applies. */
    private String ptJurisdiction;
    /** NEW is the only regime this system computes. */
    private String taxRegime;
    /** Member numbers the returns need: provident fund universal account number and ESI insurance number. Text as issued; not checked against the authority. */
    private String uan;
    private String esiNumber;
    /** PAY-021: a person with a disability, whose ESI wage ceiling comes from its own dated rule (ESI_DISABILITY_CEILING). Never assumed. */
    private boolean esiDisability;
    /** PAY-021: months (yyyy-mm, inclusive) for which this person is not charged ESI, with the reason and the document that supports it. Recorded, not judged. */
    private String esiExemptFrom, esiExemptTo, esiExemptReason, esiExemptRef;
    /** EMPLOYEE_ONLY (the employer still contributes) or BOTH. Stated by whoever records the exemption from its document; the system doesn't judge it. */
    private String esiExemptScope;
    private String updatedBy;
    private Instant updatedAt;
}
