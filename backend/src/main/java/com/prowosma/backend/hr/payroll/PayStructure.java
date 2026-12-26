package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A reusable salary structure: a named set of components (with fixed amounts) and an optional default grade. Applying it copies the components into the pay version, so editing the template later never changes pay already set. */
@Data
@Document("pay_structures")
public class PayStructure {
    @Id private String id;
    private String organizationId;
    private String name;
    private String description;
    private String gradeId;
    private List<PayAssignment.Item> items = new ArrayList<>();
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
}
