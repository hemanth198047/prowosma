package com.prowosma.backend.ops;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/** Indexes for the document-style modules built on {@link OpsStore}. Unique indexes are only put on fields that are always present. */
@Component
public class OpsModuleIndexes {
    private static final Logger log = LoggerFactory.getLogger(OpsModuleIndexes.class);
    private final MongoTemplate mongo;

    public OpsModuleIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private void ix(String coll, boolean unique, String... fields) {
        Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC);
        try { mongo.indexOps(coll).ensureIndex(unique ? i.unique() : i); } catch (RuntimeException e) { log.warn("index on {} could not be created: {}", coll, e.getClass().getSimpleName()); }
    }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        ix("exp_claims", true, "organizationId", "number"); ix("exp_claims", false, "organizationId", "employee", "status"); ix("exp_claims", false, "organizationId", "lines.dupKey");
        ix("exp_advances", true, "organizationId", "number"); ix("exp_trips", true, "organizationId", "number"); ix("exp_budgets", true, "organizationId", "code");
        ix("exp_card_lines", true, "organizationId", "_h_key");
        ix("ast_assets", true, "organizationId", "tag"); ix("ast_assets", false, "organizationId", "status"); ix("ast_assignments", false, "organizationId", "assetId", "at"); ix("ast_maintenance", false, "organizationId", "assetId");
        ix("ast_requests", true, "organizationId", "number"); ix("ops_audit", false, "organizationId", "type", "refId", "at");
    }
}
