package com.prowosma.backend.accounting.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/**
 * Indexes for the accounting collections. The unique ones are part of the accounting rules, not just speed: they stop a duplicate account code,
 * a duplicate journal number and, above all, the same posting key being posted twice, even when two requests race.
 */
@Component
public class AccIndexes {
    private static final Logger log = LoggerFactory.getLogger(AccIndexes.class);
    private final MongoTemplate mongo;
    public AccIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private static Index on(boolean unique, String... fields) {
        Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC);
        return unique ? i.unique() : i;
    }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            mongo.indexOps("acc_statement_lines").ensureIndex(on(false, "organizationId", "accountId", "date"));
            mongo.indexOps("acc_exchange_rates").ensureIndex(on(true, "organizationId", "currency", "date"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(false, "organizationId", "foreignCurrency", "date"));
            mongo.indexOps("acc_accounts").ensureIndex(on(true, "organizationId", "code"));
            mongo.indexOps("acc_fiscal_years").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("acc_settings").ensureIndex(on(true, "organizationId"));
            mongo.indexOps("acc_member_roles").ensureIndex(on(true, "organizationId", "email"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(true, "organizationId", "idempotencyKey"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(true, "organizationId", "number"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(false, "organizationId", "date"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(false, "organizationId", "lines.accountId", "date"));
            mongo.indexOps("acc_journal_entries").ensureIndex(on(false, "organizationId", "reversesId"));
            mongo.indexOps("acc_drafts").ensureIndex(on(false, "organizationId", "status", "updatedAt"));
            mongo.indexOps("acc_parties").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("acc_invoices").ensureIndex(on(false, "organizationId", "number"));   // numbers come from an atomic counter; a unique index would need a partial filter to skip drafts
            mongo.indexOps("acc_invoices").ensureIndex(on(false, "organizationId", "status", "issueDate"));
            mongo.indexOps("acc_receipts").ensureIndex(on(false, "organizationId", "invoiceId"));
            mongo.indexOps("acc_receipts").ensureIndex(on(true, "organizationId", "idempotencyKey"));   // every receipt has one: the caller's key or a generated one
            mongo.indexOps("acc_vendors").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("acc_bills").ensureIndex(on(false, "organizationId", "number"));
            mongo.indexOps("acc_bills").ensureIndex(on(false, "organizationId", "status", "issueDate"));
            mongo.indexOps("acc_payments").ensureIndex(on(false, "organizationId", "billId"));
            mongo.indexOps("acc_payments").ensureIndex(on(true, "organizationId", "idempotencyKey"));
            mongo.indexOps("acc_notes").ensureIndex(on(false, "organizationId", "side", "documentId"));
            mongo.indexOps("acc_notes").ensureIndex(on(true, "organizationId", "idempotencyKey"));
            mongo.indexOps("acc_tax_codes").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("acc_cleared_lines").ensureIndex(on(true, "organizationId", "entryId", "lineIndex"));
            mongo.indexOps("acc_cleared_lines").ensureIndex(on(false, "organizationId", "accountId"));
            mongo.indexOps("acc_period_balances").ensureIndex(on(true, "organizationId", "month"));
            mongo.indexOps("acc_reconciliations").ensureIndex(on(false, "organizationId", "accountId", "statementDate"));
            mongo.indexOps("acc_scheduled_reversals").ensureIndex(on(true, "organizationId", "entryId"));
            mongo.indexOps("acc_scheduled_reversals").ensureIndex(on(false, "status", "reverseOn"));
            mongo.indexOps("acc_audit").ensureIndex(new Index().on("organizationId", Sort.Direction.ASC).on("at", Sort.Direction.DESC));
        } catch (RuntimeException e) {
            log.warn("Accounting indexes could not be ensured: {}", e.getMessage());
        }
    }
}
