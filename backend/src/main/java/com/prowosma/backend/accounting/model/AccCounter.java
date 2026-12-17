package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Gap-free-as-possible numbering: one document per workspace and sequence, advanced with one atomic increment. */
@Data
@Document("acc_counters")
public class AccCounter {
    @Id private String id;
    private String organizationId;
    private long value;
}
