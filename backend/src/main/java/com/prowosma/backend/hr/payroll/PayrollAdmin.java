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

/** Grants payroll access to a member who isn't a workspace owner or admin. Id: org:email. */
@Data
@Document("pay_admins")
public class PayrollAdmin {
    @Id private String id;
    private String organizationId;
    private String email;
}
