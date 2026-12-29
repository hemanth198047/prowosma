package com.prowosma.backend.controller;

import com.prowosma.backend.attendance.app.AttendanceService;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.WorkSession;
import com.prowosma.backend.service.WorkSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Start / stop working on a project, and how long each person spent on it. */
@RestController
@RequestMapping("/api/work-sessions")
@RequiredArgsConstructor
public class WorkSessionController {
    private final WorkSessionService service;
    private final WorkspaceContext ws;
    private final AttendanceService attendance;

    private String org() {
        String o = ws.getWorkspaceId();
        if (o == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a workspace.");
        return o;
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication auth) {
        return service.me(org(), auth.getName(), attendance.zone(org()), Instant.now());
    }

    /** Workspace roles that get the large on-screen timer. Editors by default; set app.timer.roles (comma separated) to change it. */
    @org.springframework.beans.factory.annotation.Value("${app.timer.roles:EDITOR}")
    private String timerRoles = "EDITOR";

    /**
     * What the large timer shows, for people in an eligible role only (everyone else gets 403). The start time comes from the server and so does
     * the clock reading ({@code serverNow}), so the display is right after a refresh, a sleeping laptop, another tab or a wrong PC clock. Reading
     * this never starts, stops or clocks anyone out.
     * Mode PROJECT: the project they are working on now. CLOCK_IN: no project timer, so the time since they last clocked in. NONE: neither.
     */
    /** Which roles see the large timer, so the screen and the server agree (the server still refuses everyone else). */
    @GetMapping("/editor-timer/roles")
    public Map<String, Object> editorTimerRoles() {
        return Map.of("roles", Arrays.stream(timerRoles.split(",")).map(String::trim).filter(r -> !r.isEmpty()).map(r -> r.toUpperCase(java.util.Locale.ROOT)).toList());
    }

    @GetMapping("/editor-timer")
    public Map<String, Object> editorTimer(Authentication auth) {
        var caller = attendance.caller(org(), auth.getName());
        boolean eligible = Arrays.stream(timerRoles.split(",")).map(String::trim).anyMatch(r -> r.equalsIgnoreCase(caller.role()));
        if (!eligible) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The work timer is shown to editors only.");
        Instant now = Instant.now();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("eligible", true); out.put("serverNow", now.toString());
        var log = attendance.me(caller).get("log") instanceof com.prowosma.backend.attendance.model.AttendanceLog l ? l : null;
        Object running = service.me(org(), auth.getName(), attendance.zone(org()), now).get("running");
        Instant since = null; String mode = "NONE", label = null;
        if (running instanceof WorkSession w && w.getStartedAt() != null) {
            since = w.getStartedAt(); mode = "PROJECT"; label = w.getProjectName(); out.put("projectId", w.getProjectId());
        } else if (log != null && ("WORKING".equals(log.getState()) || "ON_BREAK".equals(log.getState()))) {
            for (var sess : log.getSessions()) if (sess.getOut() == null && sess.getIn() != null) since = sess.getIn();
            if (since != null) { mode = "CLOCK_IN"; label = log.getProjectName() != null ? log.getProjectName() : "Clocked in"; }
        }
        out.put("mode", mode);
        if (since == null) return out;
        // Breaks are not work: finished breaks since the start are taken off, and a break that is still running freezes the clock.
        long breakMs = 0; Instant pausedAt = null;
        if (log != null) for (var br : log.getBreaks()) {
            if (br.getStart() == null) continue;
            Instant from = br.getStart().isAfter(since) ? br.getStart() : since;
            if (br.getEnd() == null) { if (!from.isAfter(now)) pausedAt = from; }
            else if (br.getEnd().isAfter(from)) breakMs += Duration.between(from, br.getEnd()).toMillis();
        }
        out.put("startedAt", since.plusMillis(breakMs).toString());
        out.put("onBreak", pausedAt != null);
        if (pausedAt != null) out.put("pausedAt", pausedAt.toString());
        out.put("label", label);
        return out;
    }

    @PostMapping("/start")
    public WorkSession start(@RequestBody Map<String, String> body, Authentication auth) {
        return service.start(org(), auth.getName(), body.get("projectId"), body.get("note"), Instant.now());
    }

    @PostMapping("/stop")
    public Map<String, Object> stop(@RequestBody(required = false) Map<String, String> body, Authentication auth) {
        WorkSession s = service.stop(org(), auth.getName(), body == null ? null : body.get("note"), Instant.now(), "SELF");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stopped", s);
        out.putAll(service.me(org(), auth.getName(), attendance.zone(org()), Instant.now()));
        return out;
    }

    /** Range: from/to as dates (yyyy-MM-dd, inclusive) in the workspace's time zone, or days=N back from today (0 = all time). */
    private Instant[] range(String from, String to, Integer days) {
        ZoneId zone = attendance.zone(org());
        LocalDate today = LocalDate.now(zone);
        try {
            if (from != null && !from.isBlank()) {
                LocalDate f = LocalDate.parse(from), t = to == null || to.isBlank() ? today : LocalDate.parse(to);
                if (t.isBefore(f)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end date is before the start date.");
                return new Instant[]{f.atStartOfDay(zone).toInstant(), t.plusDays(1).atStartOfDay(zone).toInstant()};
            }
        } catch (java.time.format.DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dates look like 2026-11-19.");
        }
        int d = days == null ? 30 : Math.max(0, Math.min(days, 3650));
        Instant start = d == 0 ? Instant.EPOCH : today.minusDays(d - 1L).atStartOfDay(zone).toInstant();
        return new Instant[]{start, today.plusDays(1).atStartOfDay(zone).toInstant()};
    }

    @GetMapping("/project/{projectId}")
    public Map<String, Object> project(@PathVariable String projectId, @RequestParam(required = false) String from,
                                       @RequestParam(required = false) String to, @RequestParam(required = false) Integer days, Authentication auth) {
        Instant[] r = range(from, to, days);
        return service.forProject(org(), auth.getName(), projectId, r[0], r[1], Instant.now());
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    public void export(@RequestParam(required = false) String projectId, @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to, @RequestParam(required = false) Integer days, Authentication auth,
                       jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        Instant[] r = range(from, to, days);
        ZoneId zone = attendance.zone(org());
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        Instant now = Instant.now();
        // resolve access (and any refusal) before the first byte is written
        response.setContentType("text/csv");
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"project-time.csv\"");
        java.io.Writer w = response.getWriter();
        w.write("Project,Person,Email,Started,Stopped,Minutes,Hours,Note,How it ended\n");
        java.io.IOException[] failed = new java.io.IOException[1];
        service.exportEach(org(), auth.getName(), projectId, r[0], r[1], s -> {
            if (failed[0] != null) return;
            long m = s.isRunning() ? Duration.between(s.getStartedAt(), now).toMinutes() : s.getMinutes();
            try {
                w.write(csv(s.getProjectName()) + "," + csv(s.getName()) + "," + csv(s.getEmail()) + ","
                        + f.format(s.getStartedAt().atZone(zone)) + "," + (s.isRunning() ? "running" : f.format(s.getEndedAt().atZone(zone))) + ","
                        + m + "," + String.format(Locale.ROOT, "%.2f", m / 60.0) + "," + csv(s.getNote()) + ","
                        + csv(s.isRunning() ? "" : s.getEndedBy()) + "\n");
            } catch (java.io.IOException e) { failed[0] = e; }
        });
        if (failed[0] != null) throw failed[0];
        w.flush();
    }

    /** Quotes a CSV cell, and stops spreadsheet formulas (a cell starting with = + - @). */
    public static String csv(String v) {
        if (v == null) return "";
        String s = v.replace("\r", " ").replace("\n", " ");
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    @DeleteMapping("/{id}")
    public Map<String, String> delete(@PathVariable String id, Authentication auth) {
        service.delete(org(), auth.getName(), id);
        return Map.of("message", "Removed");
    }

    /** Hourly: close sessions somebody forgot to stop (they count as 12 hours, marked AUTO so a manager can fix them). */
    @Scheduled(fixedDelayString = "${app.work-sessions.sweep-ms:3600000}", initialDelayString = "${app.work-sessions.sweep-initial-ms:120000}")
    public void closeForgotten() {
        try { service.closeForgotten(Instant.now()); } catch (RuntimeException ignored) { /* next hour */ }
    }
}
