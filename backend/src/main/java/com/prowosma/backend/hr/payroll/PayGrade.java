package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** A salary grade: a band for the monthly basic. A pay version outside the band is refused unless a reason is recorded. Editing a band affects later pay versions only. */
@Data
@Document("pay_grades")
public class PayGrade {
    @Id private String id;
    private String organizationId;
    private String name;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal minBasic;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal maxBasic;
    private boolean active = true;
    /** The band over time. A new band takes effect from a stated date that is never in the past; pay is checked against the band in force on its effective month. Empty on older grades: then minBasic and maxBasic apply throughout. */
    private java.util.List<Band> bands = new java.util.ArrayList<>();
    private String note;
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Band {
        /** First day the band applies, e.g. 2027-04-01. */
        private String from;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal min;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal max;
        private String changedBy;
        private Instant changedAt;
    }

    /** The newest band, even if it hasn't started yet. */
    public Band latestBand() {
        Band best = null;
        for (Band b : bands) if (best == null || b.getFrom().compareTo(best.getFrom()) > 0) best = b;
        if (best != null) return best;
        Band legacy = new Band(); legacy.setFrom("0000-01-01"); legacy.setMin(minBasic); legacy.setMax(maxBasic); return legacy;
    }

    /** The band in force on this date (yyyy-mm-dd). */
    public Band bandOn(String date) {
        Band best = null;
        for (Band b : bands) if (b.getFrom().compareTo(date) <= 0 && (best == null || b.getFrom().compareTo(best.getFrom()) > 0)) best = b;
        if (best != null) return best;
        Band legacy = new Band(); legacy.setFrom("0000-01-01"); legacy.setMin(minBasic); legacy.setMax(maxBasic); return legacy;
    }
}
