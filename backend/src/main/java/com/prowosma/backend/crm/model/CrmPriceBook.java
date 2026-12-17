package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** A named list of product prices (for a region, a partner tier, a customer segment). A product without an entry sells at its list price. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_price_books")
public class CrmPriceBook extends CrmBase {
    private String name;
    private String description;
    private String currency = "INR";
    private boolean active = true;
    private List<Entry> entries = new ArrayList<>();

    @Data
    public static class Entry {
        private String productId;
        private BigDecimal unitPrice;
    }
}
