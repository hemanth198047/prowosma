package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_counters")
public class HrCounter {
    @Id private String id;
    private String organizationId;
    private long value;
}
