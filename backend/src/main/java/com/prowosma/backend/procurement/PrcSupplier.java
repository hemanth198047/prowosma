package com.prowosma.backend.procurement;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("prc_suppliers")
public class PrcSupplier {
    @Id private String id;
    private String organizationId;
    private String code;
    private String name;
    private String email;
    private String phone;
    private String paymentTerms;
    /** ONBOARDING, APPROVED or BLOCKED. Only approved suppliers can be ordered from. */
    private String status = "ONBOARDING";
    private String notes;
    private String statusBy;
    private java.time.Instant createdAt;
}
