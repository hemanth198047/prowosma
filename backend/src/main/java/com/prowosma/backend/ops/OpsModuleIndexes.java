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
        ix("frm_forms", false, "key"); ix("frm_forms", false, "organizationId", "status"); ix("frm_responses", false, "organizationId", "formId", "createdAt"); ix("frm_drafts", false, "formId", "_h_code");
        ix("mf_workcenters", true, "organizationId", "code"); ix("mf_boms", false, "organizationId", "productItemId", "status"); ix("mf_orders", true, "organizationId", "number"); ix("mf_orders", false, "organizationId", "status"); ix("mf_inspections", false, "orderId");
        ix("fs_techs", true, "organizationId", "email"); ix("fs_jobs", true, "organizationId", "number"); ix("fs_jobs", false, "organizationId", "technicianEmail", "status"); ix("fs_deliveries", true, "organizationId", "number"); ix("fs_territories", false, "organizationId", "name");
        try { mongo.indexOps("fs_pings").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("expireAt", Sort.Direction.ASC).expire(0)); } catch (RuntimeException e) { log.warn("location expiry index could not be created"); }
        ix("pl_plans", false, "organizationId", "year"); ix("pl_items", false, "organizationId", "kind");
        ix("dq_projects", true, "organizationId", "key"); ix("dq_issues", true, "organizationId", "key"); ix("dq_issues", false, "projectId", "status"); ix("dq_sprints", false, "projectId", "status"); ix("dq_releases", true, "projectId", "version"); ix("dq_cases", true, "organizationId", "key"); ix("dq_runs", false, "projectId", "status"); ix("dq_incidents", true, "organizationId", "number");
        ix("sb_plans", true, "organizationId", "code"); ix("sb_subs", true, "organizationId", "number"); ix("sb_subs", false, "organizationId", "status"); ix("sb_invoices", true, "organizationId", "number"); ix("sb_invoices", false, "organizationId", "status"); ix("sb_coupons", true, "organizationId", "code"); ix("sb_events", false, "organizationId", "on");
        ix("lc_apps", false, "organizationId", "name"); ix("lc_versions", true, "organizationId", "appId", "version"); ix("lc_records", false, "organizationId", "appId", "env", "objectKey"); ix("lc_notifications", false, "organizationId", "to");
        ix("fl_instances", false, "organizationId", "type", "status"); ix("fl_instances", false, "status", "autoSyncAt"); ix("fl_bridges", false, "organizationId", "kind");
        ix("hub_logs", false, "organizationId", "provider", "at"); ix("hub_connections", false, "organizationId", "provider"); ix("px_translations", false, "organizationId", "lang"); ix("platform_events", false, "workspaceId", "at"); ix("platform_audit", false, "at");
        ix("cm_setup", false, "organizationId", "createdAt"); ix("cm_decisions", false, "organizationId", "status"); ix("cm_feedback", false, "organizationId", "from");
        ix("sg_grants", false, "organizationId", "module", "email", "status"); ix("sg_privacy", true, "organizationId", "number"); ix("sg_incidents", true, "organizationId", "number"); ix("sg_policies", false, "organizationId", "title"); ix("sg_seals", true, "organizationId", "n");
        try { mongo.indexOps("frm_drafts").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("expiresAt", Sort.Direction.ASC).expire(0)); } catch (RuntimeException e) { log.warn("draft expiry index could not be created"); }
        for (String coll : new String[]{"frm_uploads", "frm_rate", "frm_challenges"})
            try { mongo.indexOps(coll).ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("expireAt", Sort.Direction.ASC).expire(0)); } catch (RuntimeException e) { log.warn("{} expiry index could not be created", coll); }
        ix("frm_responses", false, "formId", "dedupKey", "createdAt");
        ix("brd_boards", false, "organizationId", "archived"); ix("brd_elements", false, "organizationId", "boardId", "rev"); ix("brd_comments", false, "organizationId", "boardId"); ix("brd_snapshots", false, "organizationId", "boardId");
        ix("brd_votes", false, "boardId", "round");
        ix("cm_stores", true, "slug"); ix("cm_products", true, "storeId", "slug"); ix("cm_pages", true, "storeId", "slug"); ix("cm_coupons", true, "organizationId", "code"); ix("cm_orders", true, "organizationId", "number"); ix("cm_orders", false, "storeId", "number"); ix("cm_orders", false, "organizationId", "status");
        ix("cm_returns", false, "orderId"); ix("cm_carts", false, "organizationId", "converted", "updatedAt");
        ix("cm_sales", true, "organizationId", "registerId", "clientId"); ix("cm_sales", false, "sessionId"); ix("cm_sales", true, "organizationId", "number"); ix("cm_giftcards", true, "organizationId", "_h_code");
        ix("ast_requests", true, "organizationId", "number"); ix("ops_audit", false, "organizationId", "type", "refId", "at");
    }
}
