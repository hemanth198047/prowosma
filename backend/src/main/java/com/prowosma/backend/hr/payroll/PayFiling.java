package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** One statutory return or payment the organisation has to make, as recorded by an administrator. A register only: nothing is filed or paid from here, and the due date is typed by the administrator, not worked out. */
@Data
@Document("pay_filings")
public class PayFiling {
    @Id private String id;
    private String organizationId;
    /** Free text such as "EPF ECR" or "ESI contribution". */
    private String returnType;
    /** The wage month (2026-03) or year label (2026-27) the return covers. */
    private String period;
    private String dueDate;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal amount;
    private String challanNumber;
    private String paidDate;
    /** PENDING, or FILED once paid with a reference. */
    private String status = "PENDING";
    private String note;
    /** PAY-027: the approved file prepared for this return or challan, if any (identified by its hash). Nothing is transmitted by the system. */
    private String exportId, exportSha256, exportApprovedBy;
    private Instant exportApprovedAt;
    private String createdBy;
    private Instant createdAt;
    private java.util.List<PayClaim.Receipt> proofs = new java.util.ArrayList<>();
}
