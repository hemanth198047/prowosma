package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.model.AccAuditEvent;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class AccAudit {
    private final MongoTemplate mongo;
    public AccAudit(MongoTemplate mongo) { this.mongo = mongo; }

    public void record(AccContext.Ctx c, String action, String entityType, String entityId, Map<String, Object> detail) {
        AccAuditEvent e = new AccAuditEvent();
        e.setOrganizationId(c.org()); e.setActor(c.email()); e.setAction(action); e.setEntityType(entityType); e.setEntityId(entityId);
        e.setDetail(detail == null ? new LinkedHashMap<>() : detail); e.setAt(Instant.now());
        mongo.insert(e);
    }
}
