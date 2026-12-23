package com.prowosma.backend.automationx;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Automation;
import com.prowosma.backend.repository.AutomationRepository;
import com.prowosma.backend.service.AutomationService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * Ready-made rules, copying a rule, a per-rule hourly limit, and a monitoring view of what rules have run and failed.
 * Not built: parallel branches, loops, delays, variables beyond {{field}} text, outbound HTTP calls (they need an approved-destinations list and a credential
 * vault first), retries, failure e-mails, sub-workflows, and a drag-and-drop canvas.
 */
@Service
public class AutomationHub {
    public record Template(String key, String name, String description, String triggerType, Map<String, Object> triggerConfig, List<Automation.Condition> conditions, List<Map<String, Object>> actions) {}

    private final AutomationRepository repo;
    private final AutomationService automations;
    private final WorkspaceContext ws;

    public AutomationHub(AutomationRepository repo, AutomationService automations, WorkspaceContext ws) { this.repo = repo; this.automations = automations; this.ws = ws; }

    private static Automation.Condition cond(String field, String op, String value) { Automation.Condition c = new Automation.Condition(); c.setField(field); c.setOperator(op); c.setValue(value); return c; }
    private static Map<String, Object> act(String type, Map<String, Object> cfg) { return Map.of("type", type, "config", cfg); }

    public static List<Template> templates() {
        return List.of(
            new Template("high-priority-alert", "Tell me when a high-priority task is created", "Sends a notification whenever a new task is created with priority HIGH.", "TASK_CREATED", Map.of(), List.of(cond("priority", "equals", "HIGH")),
                List.of(act("SEND_NOTIFICATION", Map.of("title", "High-priority task", "message", "New high-priority task: {{title}}")))),
            new Template("done-comment", "Comment when a task is done", "Adds a comment to a task as soon as it is marked done.", "TASK_STATUS_CHANGED", Map.of("status", "DONE"), List.of(),
                List.of(act("POST_COMMENT", Map.of("comment", "Marked done. Check that nothing is left open.")))),
            new Template("review-follow-up", "Create a review task when a task is done", "Creates a follow-up task named Review, due in 2 days, in the same project.", "TASK_STATUS_CHANGED", Map.of("status", "DONE"), List.of(),
                List.of(act("CREATE_TASK", Map.of("title", "Review: {{title}}", "description", "Check the result of {{title}}.", "priority", "MEDIUM", "dueInDays", 2)))),
            new Template("weekly-reminder", "Monday morning reminder", "Sends a notification every Monday at 9:00 server time.", "SCHEDULED", Map.of("cronExpr", "0 9 * * MON"), List.of(),
                List.of(act("SEND_NOTIFICATION", Map.of("title", "New week", "message", "Plan the week: check tasks due and anything blocked."))))
        );
    }

    public Automation fromTemplate(String key, String author) {
        Template t = templates().stream().filter(x -> x.key().equals(key)).findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such template."));
        Automation a = new Automation();
        a.setName(t.name()); a.setDescription(t.description()); a.setTriggerType(t.triggerType()); a.setTriggerConfig(new HashMap<>(t.triggerConfig())); a.setConditions(new ArrayList<>(t.conditions()));
        List<Automation.Action> actions = new ArrayList<>();
        for (Map<String, Object> m : t.actions()) { Automation.Action x = new Automation.Action(); x.setType((String) m.get("type")); @SuppressWarnings("unchecked") Map<String, Object> cfg = new HashMap<>((Map<String, Object>) m.get("config")); x.setConfig(cfg); actions.add(x); }
        a.setActions(actions);
        a.setEnabled(false); // the person looks it over and turns it on
        return automations.create(a, author);
    }

    private Automation mine(String id) {
        Automation a = repo.findById(id).orElse(null);
        if (a == null || ws.getWorkspaceId() == null || !ws.getWorkspaceId().equals(a.getOrganizationId())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That rule doesn't exist.");
        return a;
    }

    /** A copy that starts switched off, with its own history. */
    public Automation duplicate(String id, String author) {
        Automation src = mine(id);
        Automation a = new Automation();
        a.setName(("Copy of " + src.getName()).substring(0, Math.min(120, ("Copy of " + src.getName()).length()))); a.setDescription(src.getDescription()); a.setTriggerType(src.getTriggerType());
        a.setTriggerConfig(src.getTriggerConfig() == null ? null : new HashMap<>(src.getTriggerConfig())); a.setConditionOperator(src.getConditionOperator()); a.setMaxRunsPerHour(src.getMaxRunsPerHour());
        List<Automation.Condition> cs = new ArrayList<>(); if (src.getConditions() != null) for (Automation.Condition c : src.getConditions()) cs.add(cond(c.getField(), c.getOperator(), c.getValue())); a.setConditions(cs);
        List<Automation.Action> as = new ArrayList<>(); if (src.getActions() != null) for (Automation.Action x : src.getActions()) { Automation.Action n = new Automation.Action(); n.setType(x.getType()); n.setConfig(x.getConfig() == null ? null : new HashMap<>(x.getConfig())); as.add(n); } a.setActions(as);
        a.setEnabled(false);
        return automations.create(a, author);
    }

    public Automation setLimit(String id, int perHour) {
        if (perHour < 1 || perHour > 10000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The limit is 1 to 10,000 runs an hour.");
        Automation a = mine(id); a.setMaxRunsPerHour(perHour); return repo.save(a);
    }

    public Map<String, Object> analytics() {
        List<Map<String, Object>> rows = new ArrayList<>(); long runs = 0, fails = 0;
        for (Automation a : automations.getAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId()); m.put("name", a.getName()); m.put("enabled", a.isEnabled()); m.put("trigger", a.getTriggerType()); m.put("runs", a.getRunCount()); m.put("failures", a.getFailCount()); m.put("lastRunAt", a.getLastRunAt()); m.put("maxRunsPerHour", a.getMaxRunsPerHour() > 0 ? a.getMaxRunsPerHour() : 120);
            int total = a.getRunCount() + a.getFailCount(); m.put("failurePercent", total == 0 ? null : Math.round(a.getFailCount() * 1000.0 / total) / 10.0);
            List<Map<String, Object>> recent = new ArrayList<>();
            if (a.getRecentLogs() != null) for (Automation.ExecutionLog l : a.getRecentLogs()) if (!l.isSuccess() && recent.size() < 3) recent.add(Map.of("at", String.valueOf(l.getExecutedAt()), "message", l.getMessage() == null ? "" : l.getMessage()));
            m.put("recentFailures", recent);
            rows.add(m); runs += a.getRunCount(); fails += a.getFailCount();
        }
        rows.sort((x, y) -> Integer.compare((Integer) y.get("failures"), (Integer) x.get("failures")));
        return Map.of("rules", rows, "totalRuns", runs, "totalFailures", fails);
    }
}
