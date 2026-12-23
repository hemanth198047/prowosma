package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** An address that must not get marketing. The id is workspace + hash of the address, so adding twice is harmless and lookups are exact. */
@Data
@Document("crm_suppressions")
public class CrmSuppression {
    @Id private String id;
    private String organizationId;
    private String email;
    /** UNSUBSCRIBE | BOUNCE | COMPLAINT | MANUAL */
    private String reason;
    private String source;
    private String addedBy;
    private Instant at;
}
