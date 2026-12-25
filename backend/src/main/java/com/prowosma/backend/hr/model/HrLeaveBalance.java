package com.prowosma.backend.hr.model;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Leave amounts are stored in half-days (an integer) so they are exact and can be changed with an atomic conditional update. */
@Data
@Document("hr_leave_balances")
public class HrLeaveBalance {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String typeId;
    private int year;
    private long entitledHalves;
    private long availableHalves;
    private long pendingHalves;
    private long usedHalves;
    /** Months of the year already credited (MONTHLY types), counted from the join month. */
    private int accruedMonths;
    private long carriedHalves;
    /** Set once the carry-over for this year has been applied (even if it was nothing), so it can never be applied twice. */
    private boolean carryDone;
    /** Set once lapsed carried days have been taken off, so the lapse can't be applied twice. */
    private boolean carryExpired;
    private long expiredHalves;
}
