package com.prowosma.backend.service;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.AutomationRetry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs the retries of automation rules that failed part-way. Each retry is claimed before it runs (PENDING to RUNNING), so a second sweep or a
 * second server cannot run it twice, and it resumes after the actions that already succeeded. A retry stuck in RUNNING for 30 minutes (a crashed
 * server) is put back to PENDING once.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutomationRetryJob {
    private static final int PER_SWEEP = 200;
    private final MongoTemplate mongo;
    private final AutomationService automations;
    private final WorkspaceContext workspaceContext;

    @Scheduled(fixedDelayString = "${app.automation.retry-sweep-ms:60000}", initialDelayString = "${app.automation.retry-initial-ms:120000}")
    public void sweep() {
        try { sweepAt(LocalDateTime.now()); } catch (RuntimeException e) { log.warn("automation retry sweep failed: {}", e.getMessage()); }
    }

    /** Returns how many retries were run. */
    public int sweepAt(LocalDateTime now) {
        mongo.updateMulti(Query.query(Criteria.where("status").is("RUNNING").and("nextAt").lt(now.minusMinutes(30))), new Update().set("status", "PENDING"), AutomationRetry.class);
        int ran = 0;
        for (int i = 0; i < PER_SWEEP; i++) {
            AutomationRetry r = mongo.findAndModify(Query.query(Criteria.where("status").is("PENDING").and("nextAt").lte(now)).limit(1),
                    new Update().set("status", "RUNNING"), FindAndModifyOptions.options().returnNew(true), AutomationRetry.class);
            if (r == null) break;
            RequestAttributes previous = RequestContextHolder.getRequestAttributes();
            RequestContextHolder.setRequestAttributes(new Plain());
            try {
                workspaceContext.setWorkspaceId(r.getOrganizationId());
                if (automations.runRetry(r)) ran++;
            } catch (RuntimeException e) {
                log.warn("automation retry {} failed to run: {}", r.getId(), e.getMessage());
                mongo.remove(r);
            } finally { RequestContextHolder.setRequestAttributes(previous); }
        }
        return ran;
    }

    private static final class Plain implements RequestAttributes {
        private final Map<String, Object> map = new HashMap<>();
        public Object getAttribute(String name, int scope) { return map.get(name); }
        public void setAttribute(String name, Object value, int scope) { map.put(name, value); }
        public void removeAttribute(String name, int scope) { map.remove(name); }
        public String[] getAttributeNames(int scope) { return map.keySet().toArray(new String[0]); }
        public void registerDestructionCallback(String name, Runnable callback, int scope) { }
        public Object resolveReference(String key) { return null; }
        public String getSessionId() { return "background"; }
        public Object getSessionMutex() { return this; }
    }
}
