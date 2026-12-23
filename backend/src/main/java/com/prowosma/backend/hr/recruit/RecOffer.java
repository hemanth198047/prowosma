package com.prowosma.backend.hr.recruit;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("rec_offers")
public class RecOffer {
    @Id private String id;
    private String organizationId;
    private String applicationId;
    private String designationId;
    private String startDate;
    @org.springframework.data.mongodb.core.mapping.Field(targetType = org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128)
    private java.math.BigDecimal monthlyAmount;
    private String currency;
    /** DRAFT, PENDING_APPROVAL, APPROVED, SENT, ACCEPTED, DECLINED, WITHDRAWN or CONVERTED. */
    private String status = "DRAFT";
    private String preparedBy;
    private String approvedBy;
    private String negotiationNotes;
    private String employeeId;
    private java.time.Instant createdAt;
}
