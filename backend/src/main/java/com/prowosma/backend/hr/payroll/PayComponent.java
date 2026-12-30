package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A pay component: an earning or a deduction, fixed per employee or a percentage. Basic salary isn't a component; it is on the pay assignment. */
@Data
@Document("pay_components")
public class PayComponent {
    @Id private String id;
    private String organizationId;
    private String name;
    /** EARNING or DEDUCTION. */
    private String kind;
    /** FIXED (amount set per employee), PERCENT_OF_BASIC, or PERCENT_OF_GROSS (deductions only). */
    private String calc;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal percent;
    /** How the earning counts toward the statutory wage: BASIC_DA (wages), EXCLUDED (an excluded payment, subject to the add-back test) or NOT_PART (outside the test). Null until classified; a statutory run refuses unclassified earnings. */
    private String wageClass;
    private boolean taxable = true;
    private boolean active = true;
    /** When not empty, only people in one of these grades may be given this component, unless an exception reason is recorded on the pay version. */
    private java.util.List<String> eligibleGradeIds = new java.util.ArrayList<>();
    private int sortOrder;
}
