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

/** Payroll settings, one per workspace (id = workspace id). */
@Data
@Document("pay_settings")
public class PaySettings {
    @Id private String id;
    private String organizationId;
    private String currency;
    private boolean requireSeparateApprover = true;
}
