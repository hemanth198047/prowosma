package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A salary advance or loan recovered through payroll in equal monthly instalments, interest-free. Paying the money out is an accounting step outside payroll. */
@Data
@Document("pay_loans")
public class PayLoan {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    /** ADVANCE or LOAN. */
    private String kind;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal principal;
    private int count;
    /** Yearly interest in percent on a LOAN, worked on the reducing balance; zero or null means interest-free. Advances never carry interest. */
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal annualRatePercent;
    /** The accounting entry that recorded handing the money over, if one was recorded. Payroll never pays anyone. */
    private String payoutEntryId;
    private String payoutDate;
    /** Raised each time a payout is reversed, so a corrected second payout gets its own posting key and is not swallowed as a duplicate of the first. */
    private int payoutVersion;
    private String lastReversalEntryId;
    private String payoutBy;
    /** Set while a payout entry is being posted, so a cancel cannot slip in between and a retry after a crash can take over once it has expired. */
    private Long payoutClaimedAt;
    private String firstMonth;
    private String lastMonth;
    /** ACTIVE, CLOSED or CANCELLED. */
    private String status = "ACTIVE";
    private String note;
    /** Set when a final settlement closed this loan, so undoing the settlement can reopen it. */
    private String closedBySettlementId;
    private String createdBy;
    private Instant createdAt;
}
