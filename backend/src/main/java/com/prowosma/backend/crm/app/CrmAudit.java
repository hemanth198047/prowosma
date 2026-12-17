package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.model.CrmAuditEvent;
import org.slf4j.MDC;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Writes the append-only audit trail. Secret-looking fields are dropped before anything is stored. */
@Component
public class CrmAudit {
    private static final Set<String> SECRET_WORDS = Set.of("password", "secret", "token", "apikey", "credential");
    private final MongoTemplate mongo;

    public CrmAudit(MongoTemplate mongo) { this.mongo = mongo; }

    public void record(CrmContext.Ctx ctx, String action, String objectType, String recordId, Map<String, Object> changes, String reason) {
        CrmAuditEvent e = new CrmAuditEvent();
        e.setOrganizationId(ctx.org());
        e.setActor(ctx.email());
        e.setAt(Instant.now());
        e.setAction(action);
        e.setObjectType(objectType);
        e.setRecordId(recordId);
        e.setReason(reason);
        e.setCorrelationId(MDC.get("correlationId") != null ? MDC.get("correlationId") : MDC.get("requestId"));
        if (changes != null) changes.forEach((k, v) -> { if (!secret(k)) e.getChanges().put(k, v); });
        mongo.insert(e);
    }

    static boolean secret(String field) {
        String f = field == null ? "" : field.toLowerCase(Locale.ROOT);
        return SECRET_WORDS.stream().anyMatch(f::contains);
    }
}
