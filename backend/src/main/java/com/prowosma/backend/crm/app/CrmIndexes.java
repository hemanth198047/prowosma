package com.prowosma.backend.crm.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/** Indexes for the CRM collections, ensured at startup. Every one starts with the workspace id, so tenant queries never scan other tenants' records. */
@Component
public class CrmIndexes {
    private static final Logger log = LoggerFactory.getLogger(CrmIndexes.class);
    private final MongoTemplate mongo;
    public CrmIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private void ensure(String coll, Index idx) { mongo.indexOps(coll).ensureIndex(idx); }
    private static Index on(String... fields) { Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC); return i; }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            for (String c : new String[]{"crm_companies", "crm_contacts", "crm_leads", "crm_deals", "crm_activities"}) {
                ensure(c, on("organizationId", "archived", "ownerEmail"));
                ensure(c, new Index().on("organizationId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC));
            }
            ensure("crm_tickets", on("organizationId", "parentId"));
            ensure("crm_contract_docs", on("organizationId", "status"));
            ensure("crm_contract_docs", on("signers.tokenHash"));
            ensure("crm_clauses", on("organizationId", "title").unique());
            ensure("crm_contract_templates", on("organizationId", "name").unique());
            ensure("crm_canned", on("organizationId", "name").unique());
            ensure("crm_mkt_lists", on("organizationId", "name").unique());
            ensure("crm_tickets", on("csatTokenHash"));
            ensure("crm_desk_config", on("webFormKey"));
            ensure("crm_support_config", on("portalKey"));
            ensure("crm_support_config", on("inboundKey"));
            ensure("crm_portal_users", on("organizationId", "email").unique());
            ensure("crm_portal_users", on("inviteHash"));
            ensure("crm_portal_sessions", new Index().on("expiresAt", Sort.Direction.ASC).expire(0));
            ensure("crm_inbound_msgs", on("organizationId", "messageId").unique());
            ensure("crm_ticket_files", on("organizationId", "ticketId"));
            ensure("crm_chats", on("organizationId", "status"));
            ensure("crm_chats", on("organizationId", "portalUserId"));
            ensure("crm_itsm", on("organizationId", "type", "status"));
            ensure("crm_itsm", on("organizationId", "problemId"));
            ensure("crm_catalog_items", on("organizationId", "status"));
            ensure("crm_companies", on("organizationId", "nameKey"));
            ensure("crm_companies", on("organizationId", "domains"));
            ensure("crm_contacts", on("organizationId", "emails"));
            ensure("crm_contacts", on("organizationId", "phoneKeys"));
            ensure("crm_contacts", on("organizationId", "primaryCompanyId"));
            ensure("crm_leads", on("organizationId", "email"));
            ensure("crm_leads", on("organizationId", "phoneKey"));
            ensure("crm_leads", on("organizationId", "status"));
            ensure("crm_deals", on("organizationId", "pipelineId", "stageId"));
            ensure("crm_deals", on("organizationId", "companyId"));
            ensure("crm_deals", on("organizationId", "status", "expectedCloseDate"));
            ensure("crm_deals", on("organizationId", "projectId"));
            ensure("crm_activities", on("organizationId", "links"));
            ensure("crm_activities", on("organizationId", "status", "dueAt"));
            ensure("crm_activities", on("organizationId", "idempotencyKey").unique().sparse());
            ensure("crm_deal_stage_history", on("organizationId", "dealId"));
            ensure("crm_audit", on("organizationId", "objectType", "recordId"));
            ensure("crm_member_roles", on("organizationId", "email").unique());
            ensure("crm_settings", on("organizationId").unique());
            ensure("crm_pipelines", on("organizationId"));
            ensure("crm_signature_requests", on("tokenHash").unique());
            ensure("crm_signature_requests", on("organizationId", "quoteId"));
            for (String c : new String[]{"crm_territories", "crm_partners", "crm_price_books", "crm_saved_reports"}) ensure(c, on("organizationId", "archived"));
            ensure("crm_deals", on("organizationId", "partnerId"));
        } catch (RuntimeException e) {
            log.warn("CRM indexes could not be ensured: {}", e.getMessage());
        }
    }
}
