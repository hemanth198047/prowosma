package com.prowosma.backend.service;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Automation;
import com.prowosma.backend.model.Task;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
 * Runs "Task becomes overdue" rules. Only workspaces that have such a rule switched on are looked at. A task fires once per due date
 * (a new due date makes it eligible again); finished tasks never fire. Each workspace is handled with its own workspace context,
 * so the rules and their actions only ever touch that workspace.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskOverdueJob {
    private static final int PER_WORKSPACE = 500;

    private final MongoTemplate mongo;
    private final TaskService tasks;
    private final WorkspaceContext workspaceContext;

    @Scheduled(fixedDelayString = "${app.automation.overdue-sweep-ms:900000}", initialDelayString = "${app.automation.overdue-initial-ms:150000}")
    public void sweep() {
        try { sweepAt(LocalDateTime.now()); } catch (RuntimeException e) { log.warn("overdue sweep failed: {}", e.getMessage()); }
    }

    /** Returns how many tasks were handed to the rules. */
    public int sweepAt(LocalDateTime now) {
        List<String> orgs = mongo.findDistinct(Query.query(Criteria.where("triggerType").is("TASK_OVERDUE").and("enabled").is(true)), "organizationId", Automation.class, String.class);
        int fired = 0;
        for (String org : orgs) {
            if (org == null) continue;
            RequestAttributes previous = RequestContextHolder.getRequestAttributes();
            RequestContextHolder.setRequestAttributes(new Plain());
            try {
                workspaceContext.setWorkspaceId(org);
                Query q = Query.query(Criteria.where("organizationId").is(org).and("dueDate").lt(now).and("status").nin(Task.FINISHED_STATUSES)).limit(PER_WORKSPACE);
                for (Task t : mongo.find(q, Task.class)) {
                    if (t.getDueDate() == null || t.getDueDate().equals(t.getOverdueFiredFor())) continue;
                    // claim first, so a second sweep (or a second server) cannot run the rules again for the same due date
                    long claimed = mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("dueDate").is(t.getDueDate()).and("overdueFiredFor").ne(t.getDueDate())),
                            new Update().set("overdueFiredFor", t.getDueDate()), Task.class).getModifiedCount();
                    if (claimed == 0) continue;
                    tasks.fireAutomations("TASK_OVERDUE", t, null);
                    fired++;
                }
            } catch (RuntimeException e) {
                log.warn("overdue sweep failed for a workspace: {}", e.getMessage());
            } finally {
                RequestContextHolder.setRequestAttributes(previous);
            }
        }
        return fired;
    }

    /** A request scope for a background thread, so the workspace context bean can be used outside a web request. */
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
