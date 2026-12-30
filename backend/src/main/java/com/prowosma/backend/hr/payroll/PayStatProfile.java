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
    private String updatedBy;
    private Instant updatedAt;
}
