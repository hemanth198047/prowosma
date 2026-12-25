package com.prowosma.backend.hr.model;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Leave amounts are stored in half-days (an integer) so they are exact and can be changed with an atomic conditional update. */
@Data
@Document("hr_leave_types")
public class HrLeaveType {
    @Id private String id;
    private String organizationId;
    private String name;
    private String code; // short label, e.g. AL
    private int daysPerYearHalves;
    private boolean paid = true;
    private boolean active = true;
    /** UPFRONT: the whole year is available on 1 January. MONTHLY: it is earned month by month, from the join month. */
    private String accrual = "UPFRONT";
    /** The most unused leave that can be carried into the next year, in half-days. 0 = none. */
    private int carryOverMaxHalves;
    /** Month (1-12) at the end of which days carried in from the year before lapse if still unused. 0 = they never lapse. */
    private int carryExpiryMonth;
    /** The most (in half-days) that can be paid out per person per year. 0 = this type cannot be paid out while employed. */
    private int encashMaxHalves;
    /** Days that must be left after a pay-out, in half-days. */
    private int encashKeepHalves;

    /** Different amounts for part of the workforce. A field left null follows the type. Most specific match wins: department, then location, then country, then employment type. */
    private java.util.List<Override> overrides = new java.util.ArrayList<>();

    @Data
    public static class Override {
        private String scope;   // DEPARTMENT, LOCATION, COUNTRY, EMPLOYMENT_TYPE
        private String value;   // department id, location text, country text or employment type
        private Integer daysPerYearHalves;
        private Integer carryOverMaxHalves;
        private Integer encashMaxHalves;
        private Integer encashKeepHalves;
    }
}
