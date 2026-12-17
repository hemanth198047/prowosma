package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_products")
public class CrmProduct extends CrmBase {
    private String sku;
    private String name;
    private String description;
    private String category;
    private String unit = "each";
    private BigDecimal unitPrice;
    private String currency = "INR";
    private BigDecimal taxPct = BigDecimal.ZERO;
    private boolean active = true;
}
