package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * PAY-017: what one declaration category may do in one tax year and regime. Nothing ships: a rule exists only because someone entered it from the tax authority's own text
 * (provision, source URL, date checked) and a second person recorded that the payroll/CA acceptance test passed. Until then a declaration is kept and reviewed but changes no tax.
 */
@Data
@Document("pay_decl_rules")
public class PayDeclRule {
    @Id private String id;
    private String organizationId;
    private String jurisdiction;
    private int taxYear;                 // the year the tax year starts in: 2026 means 2026-27
    private String regime;               // NEW or OLD
    private String category;             // upper-cased, matches the declaration's category
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal limitAmount;   // null only when noLimit is true: the text sets none
    private boolean noLimit;
    private boolean reducesTaxableIncome;
    private String provision;            // e.g. the section reference as written by the authority
    private String sourceTitle;
    private String sourceUrl;
    private String verifiedOn;
    private String status = "DRAFT";     // DRAFT, ACCEPTED, VOID
    private String createdBy;
    private Instant createdAt;
    private String acceptedBy, acceptedName, acceptedRole, acceptanceTestRef;
    private Instant acceptedAt;
    private String voidedBy;
    private Instant voidedAt;
}
