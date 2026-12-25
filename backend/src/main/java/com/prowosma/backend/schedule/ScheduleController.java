package com.prowosma.backend.schedule;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Scheduling and timesheets under /api/schedule, and the open booking routes under /api/public/booking. */
@RestController
public class ScheduleController {
    private final OpsContext context;
    private final ScheduleService svc;

    public ScheduleController(OpsContext context, ScheduleService svc) { this.context = context; this.svc = svc; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), ScheduleService.MODULE); }
    private static int repeat(Object v) { try { return Integer.parseInt(String.valueOf(v)); } catch (NumberFormatException e) { throw com.prowosma.backend.ops.OpsException.invalid("INVALID_REPEAT", "A booking can repeat for 1 to 12 weeks."); } }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? null : String.valueOf(b.get(k)); }

    @GetMapping("/api/schedule/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager(), "email", ctx(a).email()); }
    @GetMapping("/api/schedule/hours") public SchHours hours(Authentication a, @RequestParam(required = false) String email) { OpsContext.Ctx c = ctx(a); if (email != null && !email.equalsIgnoreCase(c.email())) c.requireManager(); return svc.hours(c, email); }
    @PutMapping("/api/schedule/hours") public SchHours saveHours(Authentication a, @RequestParam(required = false) String email, @RequestBody Map<String, Object> b) { return svc.saveHours(ctx(a), email, b); }

    @GetMapping("/api/schedule/timesheet") public Map<String, Object> timesheet(Authentication a, @RequestParam(required = false) String week) { return svc.timesheet(ctx(a), week); }
    @PostMapping("/api/schedule/timesheet/submit") public Map<String, Object> submit(Authentication a, @RequestBody Map<String, Object> b) { return svc.submit(ctx(a), s(b, "week")); }
    @GetMapping("/api/schedule/timesheets/pending") public List<Map<String, Object>> pending(Authentication a) { return svc.pendingSheets(ctx(a)); }
    @PostMapping("/api/schedule/timesheets/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.decide(ctx(a), id, true, null); }
    @PostMapping("/api/schedule/timesheets/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.decide(ctx(a), id, false, s(b, "note")); }
    @PostMapping("/api/schedule/timesheets/{id}/lock") public Map<String, Object> lock(Authentication a, @PathVariable String id) { return svc.lock(ctx(a), id); }
    @PostMapping("/api/schedule/timesheets/{id}/reopen") public ResponseEntity<Void> reopen(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { svc.reopen(ctx(a), id, s(b, "reason")); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/schedule/utilization") public List<Map<String, Object>> utilization(Authentication a, @RequestParam String from, @RequestParam String to) { return svc.utilization(ctx(a), from, to); }

    @GetMapping("/api/schedule/types") public List<Map<String, Object>> types(Authentication a) { return svc.types(ctx(a)); }
    @PostMapping("/api/schedule/types") public ResponseEntity<Map<String, Object>> createType(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveType(ctx(a), null, b)); }
    @PutMapping("/api/schedule/types/{id}") public Map<String, Object> editType(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveType(ctx(a), id, b); }
    @GetMapping("/api/schedule/bookings") public List<Map<String, Object>> bookings(Authentication a) { return svc.myBookings(ctx(a)); }
    @DeleteMapping("/api/schedule/bookings/{id}") public ResponseEntity<Void> cancel(Authentication a, @PathVariable String id, @RequestParam(required = false) String reason) { svc.cancelMine(ctx(a), id, reason); return ResponseEntity.noContent().build(); }

    @GetMapping("/api/schedule/resources") public List<Map<String, Object>> resources(Authentication a) { return svc.resources(ctx(a)); }
    @PostMapping("/api/schedule/resources") public ResponseEntity<Map<String, Object>> createResource(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveResource(ctx(a), null, b)); }
    @PutMapping("/api/schedule/resources/{id}") public Map<String, Object> editResource(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveResource(ctx(a), id, b); }
    @PostMapping("/api/schedule/resources/{id}/reservations") public ResponseEntity<Map<String, Object>> reserve(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.reserve(ctx(a), id, s(b, "start"), s(b, "end"), s(b, "purpose"))); }
    @GetMapping("/api/schedule/resources/{id}/reservations") public List<Map<String, Object>> reservations(Authentication a, @PathVariable String id, @RequestParam String from, @RequestParam String to) { return svc.reservations(ctx(a), id, from, to); }

    @GetMapping("/api/schedule/calendar.ics")
    public ResponseEntity<byte[]> ics(Authentication a) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8")).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"my-schedule.ics\"").header("X-Content-Type-Options", "nosniff").body(svc.icsFor(ctx(a)).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/api/public/booking/{publicId}") public Map<String, Object> page(@PathVariable String publicId) { return svc.publicPage(publicId); }
    @GetMapping("/api/public/booking/{publicId}/slots") public List<String> slots(@PathVariable String publicId, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return svc.publicSlots(publicId, from, to); }
    @PostMapping("/api/public/booking/{publicId}/book") public ResponseEntity<Map<String, Object>> book(@PathVariable String publicId, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.publicBook(publicId, s(b, "start"), s(b, "name"), s(b, "email"), s(b, "note"), b != null && b.get("repeatWeeks") != null ? repeat(b.get("repeatWeeks")) : 1)); }
    @GetMapping("/api/public/booking/cancel/{token}") public Map<String, Object> bookingInfo(@PathVariable String token) { return svc.publicBookingInfo(token); }
    @PostMapping("/api/public/booking/cancel/{token}") public ResponseEntity<Void> publicCancel(@PathVariable String token, @RequestBody(required = false) Map<String, Object> b) { svc.publicCancel(token, s(b, "reason")); return ResponseEntity.noContent().build(); }
}
