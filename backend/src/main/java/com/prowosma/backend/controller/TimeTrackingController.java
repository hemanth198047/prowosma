package com.prowosma.backend.controller;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.*;
import com.prowosma.backend.repository.*;
import com.prowosma.backend.timeplan.InvoiceFromTime;
import com.prowosma.backend.util.PagedResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.*;

@RestController
@RequestMapping("/api/time")
@RequiredArgsConstructor
public class TimeTrackingController {
    private final com.prowosma.backend.service.VisibilityService visibility;

    private final TaskRepository        taskRepository;
    private final ProjectRepository     projectRepository;
    private final TeamMemberRepository  teamMemberRepository;
    private final InvoiceRepository     invoiceRepository;
    private final WorkspaceContext      workspaceContext;
    private final InvoiceFromTime       invoiceFromTime;
    private final com.prowosma.backend.repository.WorkspaceRepository workspaceRepository;
    private final com.prowosma.backend.timeplan.TimePlanService timePlan;

    /** Invoices carry hourly rates and amounts: only people whose profile may see financials. */
    private void requireMoney(Authentication auth) {
        boolean ok;
        String ws = workspaceContext.getWorkspaceId(), email = auth.getName();
        boolean financials = visibility.current().has(com.prowosma.backend.access.AccessConstants.CAP_VIEW_FINANCIALS);
        if (!financials) ok = false;
        else if (visibility.isRestricted()) ok = true;   // an access profile that includes financials was given on purpose
        else {
            boolean owner = workspaceRepository.findById(ws).map(w -> email.equalsIgnoreCase(w.getOwnerEmail())).orElse(false);
            ok = owner || teamMemberRepository.findAllByEmailAndOrganizationId(email, ws).stream().anyMatch(m -> "ADMIN".equals(m.getRole()) || "OWNER".equals(m.getRole()));
        }
        if (!ok) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Invoices are for workspace owners and admins, and profiles that include financials.");
    }

    // ── Workspace-wide time report ────────────────────────────
    @GetMapping("/report")
    public Map<String, Object> getReport(
            @RequestParam(required = false) String projectId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {

        String orgId = workspaceContext.getWorkspaceId();
        LocalDateTime fromDate = from != null ? LocalDateTime.parse(from) : LocalDateTime.now().minusDays(30);
        LocalDateTime toDate   = to   != null ? LocalDateTime.parse(to)   : LocalDateTime.now();

        List<Task> tasks = visibility.filterTasks((projectId != null
                ? taskRepository.findByProjectId(projectId)
                : taskRepository.findByOrganizationId(orgId,
                    org.springframework.data.domain.PageRequest.of(0, 2000)).getContent()).stream()
                .filter(t -> orgId != null && orgId.equals(t.getOrganizationId())).collect(Collectors.toList()));
        // hourly rates and amounts are money: shown only to people whose profile may see financials
        final boolean money = visibility.current().has(com.prowosma.backend.access.AccessConstants.CAP_VIEW_FINANCIALS);

        var policy = timePlan.policy(orgId); var rates = timePlan.rates(orgId);
        // Flatten all time logs with task/project context
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Task task : tasks) {
            if (task.getTimeLogs() == null) continue;
            Project proj = projectId != null ? null :
                    task.getProjectId() != null
                            ? projectRepository.findById(task.getProjectId()).orElse(null)
                            : null;
            for (TimeLog tl : task.getTimeLogs()) {
                if (tl.getLoggedAt() != null &&
                        (tl.getLoggedAt().isBefore(fromDate) || tl.getLoggedAt().isAfter(toDate)))
                    continue;
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("timeLogId",   tl.getId());
                e.put("minutes",     tl.getMinutes());
                e.put("hours",       Math.round(tl.getMinutes() / 60.0 * 100.0) / 100.0);
                e.put("description", tl.getDescription());
                e.put("billable",    tl.isBillable());
                // the same figure invoices and costing use: billable time only, after the rounding rule, at the entry's rate or the person's billing rate
                var rate = com.prowosma.backend.timeplan.TimePlanService.rateFor(tl.getHourlyRate(), tl.getLoggedBy(), rates);
                e.put("hourlyRate",  money ? rate.doubleValue() : 0.0);
                boolean noPerson = com.prowosma.backend.timeplan.TimeAttribution.blank(tl.getLoggedBy());
                e.put("unassignedHistorical", noPerson);
                e.put("amount",      money && tl.isBillable() && !noPerson ? com.prowosma.backend.timeplan.TimePlanService.amount(rate, timePlan.billed(policy, tl.getMinutes())).doubleValue() : 0.0);
                e.put("loggedBy",    tl.getLoggedBy());
                e.put("loggedAt",    tl.getLoggedAt());
                e.put("taskId",      task.getId());
                e.put("taskTitle",   task.getTitle());
                e.put("projectId",   task.getProjectId());
                e.put("projectName", proj != null ? proj.getName() : null);
                entries.add(e);
            }
        }

        // Summaries
        int    totalMinutes   = entries.stream().mapToInt(e -> (int) e.get("minutes")).sum();
        int    billableMinutes= entries.stream().filter(e -> (boolean) e.get("billable")).mapToInt(e -> (int) e.get("minutes")).sum();
        int unassignedMinutes = entries.stream().filter(e -> (boolean) e.get("unassignedHistorical")).mapToInt(e -> (int) e.get("minutes")).sum();
        double totalAmount    = entries.stream().mapToDouble(e -> (double) e.get("amount")).sum();

        // Group by project
        Map<String, IntSummaryStatistics> byProject = entries.stream()
                .filter(e -> e.get("projectId") != null)
                .collect(Collectors.groupingBy(
                        e -> (String) e.get("projectId"),
                        Collectors.summarizingInt(e -> (int) e.get("minutes"))));

        List<Map<String, Object>> projectBreakdown = byProject.entrySet().stream().map(en -> {
            Project p = projectRepository.findById(en.getKey()).orElse(null);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("projectId",   en.getKey());
            row.put("projectName", p != null ? p.getName() : "Unknown");
            row.put("color",       p != null ? p.getColor() : "#6366f1");
            row.put("minutes",     (int) en.getValue().getSum());
            row.put("hours",       Math.round(en.getValue().getSum() / 60.0 * 100.0) / 100.0);
            return row;
        }).sorted((a, b) -> Integer.compare((int) b.get("minutes"), (int) a.get("minutes")))
          .collect(Collectors.toList());

        // Group by member
        Map<String, Integer> byMember = new LinkedHashMap<>();
        entries.stream().filter(e -> e.get("loggedBy") != null).forEach(e -> {
            String user = (String) e.get("loggedBy");
            byMember.merge(user, (int) e.get("minutes"), Integer::sum);
        });
        List<Map<String, Object>> memberBreakdown = byMember.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .map(en -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("user",    en.getKey());
                    row.put("name",    en.getKey().contains("@") ? en.getKey().split("@")[0] : en.getKey());
                    row.put("minutes", en.getValue());
                    row.put("hours",   Math.round(en.getValue() / 60.0 * 100.0) / 100.0);
                    return row;
                }).collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("entries",          entries);
        result.put("totalMinutes",     totalMinutes);
        result.put("totalHours",       Math.round(totalMinutes / 60.0 * 100.0) / 100.0);
        result.put("billableMinutes",  billableMinutes);
        result.put("billableHours",    Math.round(billableMinutes / 60.0 * 100.0) / 100.0);
        result.put("unassignedHistoricalMinutes", unassignedMinutes);
        result.put("totalAmount",      Math.round(totalAmount * 100.0) / 100.0);
        result.put("projectBreakdown", projectBreakdown);
        result.put("memberBreakdown",  memberBreakdown);
        return result;
    }

    // ── Invoice CRUD ──────────────────────────────────────────
    @GetMapping("/invoices")
    public PagedResponse<Invoice> getInvoices(
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "50") int size, Authentication auth) {
        requireMoney(auth);
        var items = invoiceRepository.findByOrganizationId(workspaceContext.getWorkspaceId());
        return PagedResponse.ofList(items, page, Math.min(size, 200));
    }

    @PostMapping("/invoices")
    public Invoice createInvoice(@RequestBody Invoice invoice, Authentication auth) {
        requireMoney(auth);
        return invoiceFromTime.create(workspaceContext.getWorkspaceId(), auth.getName(), invoice);
    }

    @PutMapping("/invoices/{id}")
    public Invoice updateInvoice(@PathVariable String id, @RequestBody Invoice updated, Authentication auth) {
        requireMoney(auth);
        return invoiceFromTime.update(workspaceContext.getWorkspaceId(), id, updated);
    }

    @DeleteMapping("/invoices/{id}")
    public Map<String, String> deleteInvoice(@PathVariable String id, Authentication auth) {
        requireMoney(auth);
        invoiceFromTime.delete(workspaceContext.getWorkspaceId(), id);
        return Map.of("message", "Invoice deleted");
    }

    // ── Generate invoice from time logs ───────────────────────
    @PostMapping("/invoices/generate")
    public Invoice generateFromTimeLogs(@RequestBody Map<String, Object> req, Authentication auth) {
        requireMoney(auth);
        return invoiceFromTime.generate(workspaceContext.getWorkspaceId(), auth.getName(), req);
    }
}
