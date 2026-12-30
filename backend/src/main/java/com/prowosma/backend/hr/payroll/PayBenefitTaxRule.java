package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * How the employer-paid share of a benefit type is taxed on a date range: TAXABLE (all of it counts as income), NON_TAXABLE (none), or PARTLY_EXEMPT (the part above a monthly exempt amount).
 * It is data the company enters from an official source (address, date checked) with the payroll or chartered-accountant sign-off, and never something the product assumes.
 * Rules are added and ended, never edited, so a payslip from last year can still be explained. With no rule covering a benefit and income tax switched on, payroll refuses to calculate.
 */
@Data
@Document("pay_benefit_tax_rules")
public class PayBenefitTaxRule {
    @Id private String id;
    private String organizationId;
    private String benefitType;
    /** TAXABLE, NON_TAXABLE or PARTLY_EXEMPT. */
    private String treatment;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal exemptMonthlyAmount;
    private String effectiveFrom;
    private String effectiveTo;
    private String sourceUrl;
    private String verifiedOn;
    /** Who signed the rule off, and in what role (PAYROLL or CHARTERED_ACCOUNTANT). */
    private String signedOffBy;
    private String signedOffRole;
    private String note;
    private String createdBy;
    private Instant createdAt;
}
