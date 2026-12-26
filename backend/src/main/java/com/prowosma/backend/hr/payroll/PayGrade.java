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
    private String note;
    private String createdBy;
    private Instant createdAt;
}
