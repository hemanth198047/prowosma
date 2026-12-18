package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A tax code: a percentage added on top of a line's net amount. The rate is fixed once created (a rate change is a new code), because
 * posted documents snapshot the rate they used. SALES codes collect tax into a liability account; PURCHASE codes record tax paid into
 * an asset (recoverable) or liability account.
 */
@Data
@Document("acc_tax_codes")
public class AccTaxCode {
    @Id private String id;
    private String organizationId;
    private String name;
    private String kind;   // SALES | PURCHASE
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal rate;   // percent, 0 to 100, at most 4 decimals
    private String accountId;
    private boolean active = true;
    private String createdBy;
    private Instant createdAt;
}
