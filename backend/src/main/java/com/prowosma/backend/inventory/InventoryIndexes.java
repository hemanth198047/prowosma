package com.prowosma.backend.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/** Indexes for inventory and procurement collections. A SKU or warehouse code is unique per workspace. */
@Component
public class InventoryIndexes {
    private static final Logger log = LoggerFactory.getLogger(InventoryIndexes.class);
    private final MongoTemplate mongo;

    public InventoryIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    static Index on(boolean unique, String... fields) { Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC); return unique ? i.unique() : i; }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            mongo.indexOps("inv_items").ensureIndex(on(true, "organizationId", "sku"));
            mongo.indexOps("inv_warehouses").ensureIndex(on(true, "organizationId", "code"));
            mongo.indexOps("inv_stock").ensureIndex(on(false, "organizationId", "itemId"));
            mongo.indexOps("inv_lots").ensureIndex(on(false, "organizationId", "itemId", "warehouseId"));
            mongo.indexOps("inv_movements").ensureIndex(on(false, "organizationId", "itemId", "at"));
            mongo.indexOps("ops_roles").ensureIndex(on(true, "organizationId", "module", "email"));
            mongo.indexOps("prc_suppliers").ensureIndex(on(true, "organizationId", "code"));
            mongo.indexOps("prc_orders").ensureIndex(on(true, "organizationId", "number"));
            mongo.indexOps("prc_orders").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("prc_receipts").ensureIndex(on(false, "organizationId", "orderId"));
        } catch (RuntimeException e) { log.warn("inventory indexes could not be created: {}", e.getClass().getSimpleName()); }
    }
}
