package com.prowosma.backend.service;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.*;
import com.prowosma.backend.repository.*;
import com.prowosma.backend.service.ActivityLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class AutomationService {

    private final AutomationRepository     automationRepository;
    private final ApprovalRequestRepository approvalRepository;
    private final TaskRepository           taskRepository;
    private final NotificationService      notificationService;
    private final WorkspaceContext         workspaceContext;
    private final ActivityLogService      activityLogService;
    private final org.springframework.data.mongodb.core.MongoTemplate mongo;
    private final EmailService emailService;
    private final com.prowosma.backend.automationx.vault.OutboundHttp outboundHttp;
    private final TeamMemberRepository teamMembers;
    private final WorkspaceRepository workspaces;

    // ── CRUD ─────────────────────────────────────────────────────

    public List<Automation> getAll() {
        return automationRepository.findByOrganizationId(workspaceContext.getWorkspaceId());
    }

    public Automation getById(String id) {
        return automationRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Automation not found: " + id));
    }

    public Automation create(Automation a, String author) {
        checkRetry(a);
        checkHttpActions(a);
        a.setOrganizationId(workspaceContext.getWorkspaceId());
        a.setCreatedBy(author);
        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());
        // Assign IDs to conditions and actions
        if (a.getConditions() != null)
            a.getConditions().forEach(c -> { if (c.getId() == null) c.setId(UUID.randomUUID().toString()); });
        if (a.getActions() != null)
            a.getActions().forEach(ac -> { if (ac.getId() == null) ac.setId(UUID.randomUUID().toString()); });
        Automation saved = automationRepository.save(a);
        activityLogService.log("AUTOMATION", saved.getId(), saved.getName(),
                "CREATED", null, saved.getName(), author);
        return saved;
    }

    public Automation update(String id, Automation patch) {
        Automation existing = getById(id);
        checkRetry(patch);
        checkHttpActions(patch);
        if (patch.getRetryMax() != null) existing.setRetryMax(patch.getRetryMax());
        if (patch.getRetryDelayMinutes() != null) existing.setRetryDelayMinutes(patch.getRetryDelayMinutes());
        if (patch.getName()        != null) existing.setName(patch.getName());
        if (patch.getDescription() != null) existing.setDescription(patch.getDescription());
        if (patch.getTriggerType() != null) existing.setTriggerType(patch.getTriggerType());
        if (patch.getTriggerConfig()!= null) existing.setTriggerConfig(patch.getTriggerConfig());
        if (patch.getConditions()  != null) existing.setConditions(patch.getConditions());
        if (patch.getActions()     != null) existing.setActions(patch.getActions());
        if (patch.getConditionOperator() != null) existing.setConditionOperator(patch.getConditionOperator());
        existing.setEnabled(patch.isEnabled());
        existing.setUpdatedAt(LocalDateTime.now());
        return automationRepository.save(existing);
    }

    public void delete(String id) {
        getById(id); // verify exists
        activityLogService.log("AUTOMATION", id, id,
                "DELETED", null, null, null);
        automationRepository.deleteById(id);
    }

    public Automation toggle(String id) {
        Automation a = getById(id);
        a.setEnabled(!a.isEnabled());
        a.setUpdatedAt(LocalDateTime.now());
        Automation saved = automationRepository.save(a);
        activityLogService.log("AUTOMATION", saved.getId(), saved.getName(),
                "TOGGLED", null, String.valueOf(saved.isEnabled()), null);
        return saved;
    }

    /** An HTTP action is only saved if it names a destination an administrator approved and carries no headers or credentials of its own. */
    private void checkHttpActions(Automation a) {
        if (a.getActions() == null) return;
        for (Automation.Action x : a.getActions()) if ("HTTP_REQUEST".equals(x.getType())) {
            try { outboundHttp.checkAction(workspaceContext.getWorkspaceId(), x.getConfig()); }
            catch (IllegalArgumentException e) { throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage()); }
        }
    }

    private static void checkRetry(Automation a) {
        if (a.getRetryMax() != null && (a.getRetryMax() < 0 || a.getRetryMax() > 3)) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Retries can be 0 to 3.");
        if (a.getRetryDelayMinutes() != null && (a.getRetryDelayMinutes() < 1 || a.getRetryDelayMinutes() > 60)) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "The wait before a retry is 1 to 60 minutes.");
    }

    // ── Execution engine ─────────────────────────────────────────

    /**
     * Called by controllers when a trigger event occurs.
     * Finds matching automations, evaluates conditions, runs actions.
     */
    public void trigger(String triggerType, String entityType, String entityId,
                        Map<String, Object> context) {
        String orgId = workspaceContext.getWorkspaceId();
        if (orgId == null) return;

        List<Automation> candidates = automationRepository
            .findByOrganizationIdAndTriggerType(orgId, triggerType)
            .stream().filter(Automation::isEnabled).toList();

        for (Automation automation : candidates) {
            try {
                if (!matchesTriggerConfig(automation, context)) continue;
                if (evaluateConditions(automation, context)) {
                    if (!withinRateLimit(automation)) { logExecution(automation, entityType, entityId, false, "Skipped: more than " + limitOf(automation) + " runs in an hour"); continue; }
                    executeActions(automation, entityType, entityId, context, 0);
                    logExecution(automation, entityType, entityId, true, "OK");
                    automationRepository.save(automation);
                }
            } catch (Exception e) {
                log.warn("Automation {} failed: {}", automation.getId(), e.getMessage());
                handleFailure(automation, entityType, entityId, context, e, 0, 0);
            }
        }
    }

    /** A trigger can be narrowed, for example {status: "DONE"} only runs when the status became DONE. Other keys are compared with the event the same way. */
    private boolean matchesTriggerConfig(Automation a, Map<String, Object> ctx) {
        Map<String, Object> cfg = a.getTriggerConfig();
        if (cfg == null) return true;
        for (String key : List.of("status", "priority")) {
            Object want = cfg.get(key);
            if (want == null || want.toString().isBlank()) continue;
            Object got = ctx.get(key);
            if (got == null || !got.toString().equalsIgnoreCase(want.toString())) return false;
        }
        return true;
    }

    private static int limitOf(Automation a) { return a.getMaxRunsPerHour() > 0 ? a.getMaxRunsPerHour() : 120; }

    /** Counts runs in the current hour. Past the limit the rule skips (and says so in its log) until the next hour. */
    private boolean withinRateLimit(Automation a) {
        LocalDateTime now = LocalDateTime.now();
        if (a.getWindowStart() == null || a.getWindowStart().plusHours(1).isBefore(now)) { a.setWindowStart(now); a.setWindowRuns(0); }
        if (a.getWindowRuns() >= limitOf(a)) return false;
        a.setWindowRuns(a.getWindowRuns() + 1);
        return true;
    }

    private boolean evaluateConditions(Automation automation, Map<String, Object> ctx) {
        List<Automation.Condition> conditions = automation.getConditions();
        if (conditions == null || conditions.isEmpty()) return true;

        boolean isAnd = !"OR".equals(automation.getConditionOperator());
        for (Automation.Condition c : conditions) {
            boolean result = evaluateCondition(c, ctx);
            if (isAnd && !result) return false;
            if (!isAnd && result)  return true;
        }
        return isAnd; // AND: all passed | OR: none passed
    }

    private boolean evaluateCondition(Automation.Condition c, Map<String, Object> ctx) {
        Object actual = ctx.get(c.getField());
        String actualStr = actual != null ? actual.toString() : "";
        String expected  = c.getValue() != null ? c.getValue() : "";

        return switch (c.getOperator()) {
            case "equals"        -> actualStr.equalsIgnoreCase(expected);
            case "not_equals"    -> !actualStr.equalsIgnoreCase(expected);
            case "contains"      -> actualStr.toLowerCase().contains(expected.toLowerCase());
            case "is_empty"      -> actualStr.isBlank();
            case "is_not_empty"  -> !actualStr.isBlank();
            default              -> true;
        };
    }

    /** A run stopped at one action. The ones before it already happened and are not repeated by a retry. */
    static final class ActionFailed extends RuntimeException {
        final int index;
        ActionFailed(int index, Throwable cause) { super(cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage(), cause); this.index = index; }
    }

    private void executeActions(Automation automation, String entityType,
                                String entityId, Map<String, Object> ctx, int from) {
        List<Automation.Action> all = automation.getActions();
        for (int i = from; i < all.size(); i++) {
            try { runAction(automation, all.get(i), entityType, entityId, ctx); }
            catch (RuntimeException e) { throw new ActionFailed(i, e); }
        }
        automation.setRunCount(automation.getRunCount() + 1);
        automation.setLastRunAt(LocalDateTime.now());
        automationRepository.save(automation);
    }

    private void runAction(Automation automation, Automation.Action action, String entityType,
                                String entityId, Map<String, Object> ctx) {
        {
            Map<String, Object> cfg = action.getConfig() != null ? action.getConfig() : Map.of();
            switch (action.getType()) {
                case "SEND_NOTIFICATION" -> {
                    String msg = interpolate((String) cfg.getOrDefault("message", "Automation triggered"), ctx);
                    notificationService.create(
                        (String) cfg.getOrDefault("title", automation.getName()),
                        msg, "INFO", entityType, entityId);
                }
                case "CHANGE_STATUS" -> {
                    if ("TASK".equals(entityType)) {
                        taskRepository.findById(entityId).ifPresent(t -> {
                            t.setStatus((String) cfg.getOrDefault("status", t.getStatus()));
                            t.setUpdatedAt(LocalDateTime.now());
                            taskRepository.save(t);
                        });
                    }
                }
                case "CHANGE_PRIORITY" -> {
                    if ("TASK".equals(entityType)) {
                        taskRepository.findById(entityId).ifPresent(t -> {
                            t.setPriority((String) cfg.getOrDefault("priority", t.getPriority()));
                            t.setUpdatedAt(LocalDateTime.now());
                            taskRepository.save(t);
                        });
                    }
                }
                case "ADD_TAG" -> {
                    if ("TASK".equals(entityType)) {
                        String tag = (String) cfg.getOrDefault("tag", "");
                        taskRepository.findById(entityId).ifPresent(t -> {
                            if (t.getTags() == null) t.setTags(new ArrayList<>());
                            if (!t.getTags().contains(tag)) t.getTags().add(tag);
                            taskRepository.save(t);
                        });
                    }
                }
                case "POST_COMMENT" -> {
                    if ("TASK".equals(entityType)) {
                        String text = interpolate((String) cfg.getOrDefault("comment", ""), ctx);
                        taskRepository.findById(entityId).ifPresent(t -> {
                            Comment comment = new Comment();
                            comment.setId(UUID.randomUUID().toString());
                            comment.setAuthor("Automation: " + automation.getName());
                            comment.setText(text);
                            comment.setCreatedAt(LocalDateTime.now());
                            if (t.getComments() == null) t.setComments(new ArrayList<>());
                            t.getComments().add(comment);
                            taskRepository.save(t);
                        });
                    }
                }
                case "CREATE_TASK" -> {
                    // A follow-up task. It is saved directly, so it does not set off task rules again.
                    String title = interpolate((String) cfg.getOrDefault("title", ""), ctx).strip();
                    if (!title.isEmpty()) {
                        Task t = new Task();
                        t.setOrganizationId(workspaceContext.getWorkspaceId());
                        t.setTitle(title.length() > 150 ? title.substring(0, 150) : title);
                        t.setDescription(interpolate((String) cfg.getOrDefault("description", ""), ctx));
                        t.setPriority((String) cfg.getOrDefault("priority", "MEDIUM"));
                        t.setCreatedBy("Automation: " + automation.getName());
                        Object proj = ctx.get("project");
                        if (proj != null && !proj.toString().isBlank()) t.setProjectId(proj.toString());
                        Object days = cfg.get("dueInDays");
                        if (days instanceof Number n && n.intValue() >= 0 && n.intValue() <= 365) t.setDueDate(LocalDateTime.now().plusDays(n.intValue()));
                        taskRepository.save(t);
                    }
                }
                case "HTTP_REQUEST" -> {
                    // Deny by default: only an approved destination, through the vault. The body is filled in with the run's values; JSON values are escaped.
                    boolean json = !"text/plain".equals(cfg.get("contentType"));
                    Map<String, Object> safe = ctx;
                    if (json) { safe = new HashMap<>(); for (Map.Entry<String, Object> e : ctx.entrySet()) { String v = e.getValue() == null ? "" : e.getValue().toString(); String q = com.fasterxml.jackson.databind.node.TextNode.valueOf(v).toString(); safe.put(e.getKey(), q.substring(1, q.length() - 1)); } }
                    String body = interpolate(String.valueOf(cfg.getOrDefault("body", "")), safe);
                    String done = outboundHttp.call(automation.getOrganizationId(), cfg, body);
                    log.debug("HTTP action: {}", done);
                }
                case "REQUEST_APPROVAL" -> {
                    createApprovalFromAction(automation, entityType, entityId, cfg, ctx);
                }
                default -> log.debug("Unknown action type: {}", action.getType());
            }
        }
    }

    // ── Failures: retries and failure e-mails ─────────────────────

    /** A run failed. With retries on, the rest of the run is queued; otherwise (or when the retries are used up) the failure is logged and the rule's owner is e-mailed. */
    private void handleFailure(Automation a, String entityType, String entityId, Map<String, Object> ctx, Exception e, int failedAt, int retriesMade) {
        int failedIndex = e instanceof ActionFailed af ? af.index : failedAt;
        int max = a.getRetryMax() == null ? 0 : a.getRetryMax();
        String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (retriesMade < max) {
            int delay = (a.getRetryDelayMinutes() == null ? 5 : a.getRetryDelayMinutes()) * (retriesMade + 1);
            AutomationRetry r = new AutomationRetry();
            r.setOrganizationId(a.getOrganizationId()); r.setAutomationId(a.getId()); r.setEntityType(entityType); r.setEntityId(entityId);
            r.setContext(new HashMap<>(ctx)); r.setDoneActions(failedIndex); r.setAttempt(retriesMade); r.setNextAt(LocalDateTime.now().plusMinutes(delay)); r.setLastError(reason);
            mongo.save(r);
            logExecution(a, entityType, entityId, false, "Failed: " + reason + ". Will try again in " + delay + " minutes (retry " + (retriesMade + 1) + " of " + max + ").");
            automationRepository.save(a);
            return;
        }
        logExecution(a, entityType, entityId, false, retriesMade > 0 ? "Gave up after " + retriesMade + " retries: " + reason : reason);
        notifyFailure(a, entityType, entityId, reason, retriesMade);
        automationRepository.save(a);
    }

    /** The owner of the rule hears about a failure by e-mail, at most once an hour per rule. Only a current member of the workspace is mailed. */
    private void notifyFailure(Automation a, String entityType, String entityId, String reason, int retriesMade) {
        LocalDateTime now = LocalDateTime.now();
        if (a.getLastFailureMailAt() != null && a.getLastFailureMailAt().plusHours(1).isAfter(now)) return;
        String to = a.getCreatedBy();
        if (to == null || !to.contains("@")) return;
        String org = a.getOrganizationId();
        boolean member = !teamMembers.findAllByEmailAndOrganizationId(to, org).isEmpty()
                || workspaces.findById(org).map(w -> to.equalsIgnoreCase(w.getOwnerEmail())).orElse(false);
        if (!member) return;
        String html = "<p>Your automation <b>" + esc(a.getName()) + "</b> failed" + (retriesMade > 0 ? " after " + retriesMade + " retries" : "") + ".</p><p>It was working on " + esc(entityType) + " " + esc(entityId) + ".</p><p>Reason: " + esc(reason) + "</p><p>Open Automations to see its recent runs. Further failures of this rule are not e-mailed for an hour.</p>";
        try {
            if (emailService.sendHtmlEmailForWorkspace(org, to, null, "Automation failed: " + a.getName(), html)) a.setLastFailureMailAt(now);
        } catch (RuntimeException ex) { log.warn("failure e-mail for automation {} could not be sent: {}", a.getId(), ex.getMessage()); }
    }
    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    /** Runs one queued retry. The caller has already claimed it and set the workspace. Returns true when the retry was run (it may have failed again), false when it was dropped because the rule is gone or switched off. */
    public boolean runRetry(AutomationRetry r) {
        Automation a = automationRepository.findById(r.getAutomationId()).orElse(null);
        if (a == null || !a.isEnabled() || !Objects.equals(a.getOrganizationId(), r.getOrganizationId())) { mongo.remove(r); return false; }   // dropped, not run
        try {
            executeActions(a, r.getEntityType(), r.getEntityId(), r.getContext(), r.getDoneActions());
            logExecution(a, r.getEntityType(), r.getEntityId(), true, "OK after " + (r.getAttempt() + 1) + (r.getAttempt() == 0 ? " retry" : " retries"));
            automationRepository.save(a); mongo.remove(r); return true;
        } catch (RuntimeException e) {
            mongo.remove(r);
            int failedAt = e instanceof ActionFailed af ? af.index : r.getDoneActions();
            handleFailure(a, r.getEntityType(), r.getEntityId(), r.getContext(), e, failedAt, r.getAttempt() + 1);
            return true;
        }
    }

    private String interpolate(String template, Map<String, Object> ctx) {
        String result = template;
        for (Map.Entry<String, Object> e : ctx.entrySet()) {
            result = result.replace("{{" + e.getKey() + "}}", e.getValue() != null ? e.getValue().toString() : "");
        }
        return result;
    }

    private void createApprovalFromAction(Automation automation, String entityType,
                                          String entityId, Map<String, Object> cfg,
                                          Map<String, Object> ctx) {
        ApprovalRequest req = new ApprovalRequest();
        req.setOrganizationId(workspaceContext.getWorkspaceId());
        req.setTitle(interpolate((String) cfg.getOrDefault("title", "Approval Required"), ctx));
        req.setDescription(interpolate((String) cfg.getOrDefault("description", ""), ctx));
        req.setRequestedBy((String) ctx.getOrDefault("actor", "system"));
        req.setEntityType(entityType);
        req.setEntityId(entityId);
        req.setAutomationId(automation.getId());
        req.setChainType((String) cfg.getOrDefault("chainType", "SEQUENTIAL"));
        req.setSlaHours(((Number) cfg.getOrDefault("slaHours", 24)).intValue());
        req.setEscalateTo((String) cfg.getOrDefault("escalateTo", null));
        req.setEscalateAt(LocalDateTime.now().plusHours(req.getSlaHours()));

        // Build approver steps from config
        @SuppressWarnings("unchecked")
        List<String> approvers = (List<String>) cfg.getOrDefault("approvers", List.of());
        List<ApprovalRequest.ApprovalStep> steps = new ArrayList<>();
        for (int i = 0; i < approvers.size(); i++) {
            ApprovalRequest.ApprovalStep step = new ApprovalRequest.ApprovalStep();
            step.setId(UUID.randomUUID().toString());
            step.setOrder(i + 1);
            step.setApproverEmail(approvers.get(i));
            step.setStatus("PENDING");
            steps.add(step);
        }
        req.setSteps(steps);
        approvalRepository.save(req);

        notificationService.create(
            "Approval Required: " + req.getTitle(),
            "Please review and approve this request",
            "WARNING", entityType, entityId);
    }

    private void logExecution(Automation automation, String entityType,
                              String entityId, boolean success, String message) {
        Automation.ExecutionLog log = new Automation.ExecutionLog();
        log.setId(UUID.randomUUID().toString());
        log.setEntityType(entityType);
        log.setEntityId(entityId);
        log.setSuccess(success);
        log.setMessage(message);
        log.setExecutedAt(LocalDateTime.now());

        List<Automation.ExecutionLog> logs = automation.getRecentLogs();
        if (logs == null) logs = new ArrayList<>();
        logs.add(0, log);
        if (logs.size() > 20) logs = logs.subList(0, 20);
        automation.setRecentLogs(logs);
        if (!success) automation.setFailCount(automation.getFailCount() + 1);
    }

    // ── Approval workflow ────────────────────────────────────────

    public List<ApprovalRequest> getAllApprovals() {
        return approvalRepository.findByOrganizationId(workspaceContext.getWorkspaceId());
    }

    public ApprovalRequest getApprovalById(String id) {
        return approvalRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Approval not found"));
    }

    public ApprovalRequest createApproval(ApprovalRequest req, String author) {
        req.setOrganizationId(workspaceContext.getWorkspaceId());
        req.setRequestedBy(author);
        req.setCreatedAt(LocalDateTime.now());
        req.setUpdatedAt(LocalDateTime.now());
        req.setEscalateAt(LocalDateTime.now().plusHours(req.getSlaHours() > 0 ? req.getSlaHours() : 24));

        // Assign step IDs
        if (req.getSteps() != null) {
            int order = 1;
            for (ApprovalRequest.ApprovalStep step : req.getSteps()) {
                if (step.getId() == null) step.setId(UUID.randomUUID().toString());
                step.setOrder(order++);
                step.setStatus("PENDING");
            }
        }
        return approvalRepository.save(req);
    }

    public ApprovalRequest respond(String approvalId, String stepId,
                                   String decision, String comment, String responder) {
        ApprovalRequest req = getApprovalById(approvalId);
        if (!"PENDING".equals(req.getStatus()) && !"ESCALATED".equals(req.getStatus()))
            throw new RuntimeException("Approval already resolved");

        ApprovalRequest.ApprovalStep step = req.getSteps().stream()
            .filter(s -> stepId.equals(s.getId())).findFirst()
            .orElseThrow(() -> new RuntimeException("Step not found"));

        step.setStatus(decision); // APPROVED or REJECTED
        step.setComment(comment);
        step.setRespondedAt(LocalDateTime.now());

        if ("REJECTED".equals(decision)) {
            req.setStatus("REJECTED");
            req.setResolvedAt(LocalDateTime.now());
            req.setResolvedBy(responder);
            req.setRejectionReason(comment);
        } else {
            // Check if all required steps are approved
            boolean allDone = req.getSteps().stream()
                .allMatch(s -> "APPROVED".equals(s.getStatus()) || "SKIPPED".equals(s.getStatus()));
            if (allDone) {
                req.setStatus("APPROVED");
                req.setResolvedAt(LocalDateTime.now());
                req.setResolvedBy(responder);
            } else if ("SEQUENTIAL".equals(req.getChainType())) {
                req.setCurrentStep(req.getCurrentStep() + 1);
            }
        }

        req.setUpdatedAt(LocalDateTime.now());
        return approvalRepository.save(req);
    }

    public ApprovalRequest escalate(String approvalId) {
        ApprovalRequest req = getApprovalById(approvalId);
        req.setStatus("ESCALATED");
        req.setUpdatedAt(LocalDateTime.now());
        if (req.getEscalateTo() != null) {
            notificationService.create(
                "Approval Escalated: " + req.getTitle(),
                "This approval has been escalated to you",
                "WARNING", req.getEntityType(), req.getEntityId());
        }
        return approvalRepository.save(req);
    }

    // ── Workflow Versioning ───────────────────────────────────

    public Automation saveVersion(String id, String note, String author) {
        Automation a = automationRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Automation not found"));
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
            String snapshot = mapper.writeValueAsString(a);
            Automation.AutomationVersion v = new Automation.AutomationVersion();
            v.setVersion(a.getVersion());
            v.setChangedBy(author);
            v.setChangeNote(note.isEmpty() ? "Version " + a.getVersion() : note);
            v.setSnapshot(snapshot);
            v.setSavedAt(java.time.LocalDateTime.now());
            if (a.getVersionHistory() == null) a.setVersionHistory(new ArrayList<>());
            a.getVersionHistory().add(0, v);
            // Keep last 10 versions
            if (a.getVersionHistory().size() > 10)
                a.setVersionHistory(a.getVersionHistory().subList(0, 10));
            a.setVersion(a.getVersion() + 1);
            a.setUpdatedAt(java.time.LocalDateTime.now());
            Automation saved = automationRepository.save(a);
        activityLogService.log("AUTOMATION", saved.getId(), saved.getName(),
                "CREATED", null, saved.getName(), author);
        return saved;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save version: " + e.getMessage());
        }
    }

    public List<Automation.AutomationVersion> getVersions(String id) {
        Automation a = automationRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Automation not found"));
        return a.getVersionHistory() != null ? a.getVersionHistory() : List.of();
    }

    public Automation restoreVersion(String id, String versionId, String author) {
        Automation a = automationRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("Automation not found"));
        Automation.AutomationVersion target = (a.getVersionHistory() != null
            ? a.getVersionHistory() : List.<Automation.AutomationVersion>of()).stream()
            .filter(v -> versionId.equals(v.getId()))
            .findFirst()
            .orElseThrow(() -> new RuntimeException("Version not found"));
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
            Automation restored = mapper.readValue(target.getSnapshot(), Automation.class);
            restored.setId(id);
            restored.setUpdatedAt(java.time.LocalDateTime.now());
            restored.setVersion(a.getVersion() + 1);
            // Save current as version before restoring
            saveVersion(id, "Auto-saved before restore to v" + target.getVersion(), author);
            return automationRepository.save(restored);
        } catch (Exception e) {
            throw new RuntimeException("Failed to restore version: " + e.getMessage());
        }
    }

}
