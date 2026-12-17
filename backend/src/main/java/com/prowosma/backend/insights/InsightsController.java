package com.prowosma.backend.insights;

import com.prowosma.backend.insights.InsightsMetrics.Window;
import com.prowosma.backend.insights.InsightsService.Filters;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;

/**
 * Reports & Analytics. Lives under /api/analytics so the existing access gate and workspace scoping apply.
 * Every section takes the same filters, so cards, charts and drill-down always agree.
 */
@RestController
@RequestMapping("/api/analytics/insights")
public class InsightsController {

    static final int MAX_RANGE_DAYS = 366 * 5;
    private final InsightsService service;

    public InsightsController(InsightsService service) { this.service = service; }

    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                        @RequestParam(required = false) String projectId, @RequestParam(required = false) String teamId,
                                        @RequestParam(required = false) String priority, @RequestParam(required = false) String status) {
        return service.overview(filters(from, to, projectId, teamId, priority, status));
    }

    @GetMapping("/delivery")
    public Map<String, Object> delivery(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                        @RequestParam(required = false) String projectId, @RequestParam(required = false) String teamId,
                                        @RequestParam(required = false) String priority, @RequestParam(required = false) String status) {
        return service.delivery(filters(from, to, projectId, teamId, priority, status));
    }

    @GetMapping("/workload")
    public Map<String, Object> workload(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                        @RequestParam(required = false) String projectId, @RequestParam(required = false) String teamId,
                                        @RequestParam(required = false) String priority, @RequestParam(required = false) String status) {
        return service.workload(filters(from, to, projectId, teamId, priority, status));
    }

    @GetMapping("/goals")
    public Map<String, Object> goals(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                     @RequestParam(required = false) String projectId, @RequestParam(required = false) String teamId,
                                     @RequestParam(required = false) String priority, @RequestParam(required = false) String status) {
        return service.goalsSection(filters(from, to, projectId, teamId, priority, status));
    }

    /** Burndown and velocity. Only the project filter applies; dates come from the sprints themselves. */
    @GetMapping("/sprints")
    public Map<String, Object> sprints(@RequestParam(required = false) String projectId, @RequestParam(required = false) String sprintId) {
        return service.sprintsSection(filters(null, null, projectId, null, null, null), sprintId);
    }

    @GetMapping("/people")
    public Map<String, Object> people(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                      Authentication auth) {
        try {
            return service.people(filters(from, to, null, null, null, null), auth == null ? "" : auth.getName());
        } catch (SecurityException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage());
        }
    }

    /** The tasks behind a number, with the same filters the report was drawn with. */
    @GetMapping("/records")
    public Map<String, Object> records(@RequestParam String metric,
                                       @RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                       @RequestParam(required = false) String projectId, @RequestParam(required = false) String teamId,
                                       @RequestParam(required = false) String priority, @RequestParam(required = false) String status,
                                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        try {
            return service.records(filters(from, to, projectId, teamId, priority, status), metric, page, size);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    static Filters filters(String from, String to, String projectId, String teamId, String priority, String status) {
        LocalDate end, start;
        try {
            end = to == null || to.isBlank() ? LocalDate.now() : LocalDate.parse(to);
            start = from == null || from.isBlank() ? end.minusDays(29) : LocalDate.parse(from);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dates must look like 2026-11-29");
        }
        Window w = new Window(start, end);
        if (w.days() > MAX_RANGE_DAYS) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a range of five years or less");
        return new Filters(w, blankToNull(projectId), blankToNull(teamId), list(priority), list(status));
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    static Set<String> list(String csv) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (csv != null) for (String p : csv.split(",")) { String v = InsightsMetrics.norm(p, ""); if (!v.isEmpty()) out.add(v); }
        return out;
    }
}
