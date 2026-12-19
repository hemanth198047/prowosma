package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_promotions")
public class HrPromotion {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String effectiveDate;
    /** PROMOTION, TRANSFER or REVISION (title or reporting change with no step up). */
    private String kind = "PROMOTION";
    private String fromDesignationId;
    private String toDesignationId;
    private String fromDepartmentId;
    private String toDepartmentId;
    private String fromManagerId;
    private String toManagerId;
    private String reason;
    private String createdBy;
    private java.time.Instant createdAt;
}
