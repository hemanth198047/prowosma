package com.prowosma.backend.spotlight;

import com.prowosma.backend.service.AiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

/** Spotlight: kudos, Star of the month, the dashboard summary, and settings. */
@RestController
@RequestMapping("/api/spotlight")
public class SpotlightController {
    private final SpotlightService service;
    public SpotlightController(SpotlightService service) { this.service = service; }

    private static String me(Authentication a) { return a == null ? "" : a.getName(); }

    private static <T> T run(Supplier<T> s) {
        try { return s.get(); }
        catch (AiProblem e) { throw new ResponseStatusException("FAILED".equals(e.getKind()) ? HttpStatus.BAD_GATEWAY : HttpStatus.SERVICE_UNAVAILABLE, e.getMessage() + (e.getHint() == null ? "" : " " + e.getHint())); }
        catch (SpotlightService.TooManyException e) { throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, e.getMessage()); }
        catch (SecurityException e) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage()); }
        catch (IllegalStateException e) { throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage()); }
        catch (NoSuchElementException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage()); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
    }

    public record GiveRequest(String toEmail, String value, String message, String taskId, String projectId) {}
    public record PolishRequest(String draft, String value) {}
    public record Flag(boolean value) {}
    public record Reaction(String emoji) {}

    @GetMapping("/summary") public Map<String, Object> summary(Authentication a) { return run(() -> service.summary(me(a))); }
    @GetMapping("/feed") public Map<String, Object> feed(Authentication a, @RequestParam(required = false) String value,
                                                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) { return run(() -> service.feed(me(a), value, page, size)); }
    @GetMapping("/star") public Map<String, Object> star(@RequestParam(required = false) String month) { return run(() -> service.star(month)); }
    @GetMapping("/people") public List<Map<String, Object>> people(Authentication a) { return run(() -> service.people(me(a))); }
    @PostMapping("/kudos") public Map<String, Object> give(Authentication a, @RequestBody GiveRequest r) {
        return run(() -> service.give(me(a), r.toEmail(), r.value(), r.message(), r.taskId(), r.projectId()));
    }
    /** AI help with the wording of the message. Returns {text}; nothing is saved. */
    @PostMapping("/polish") public Map<String, Object> polish(Authentication a, @RequestBody PolishRequest r) { return run(() -> Map.of("text", service.polish(me(a), r.draft(), r.value()))); }
    @DeleteMapping("/kudos/{id}") public void delete(Authentication a, @PathVariable String id) { run(() -> { service.delete(me(a), id); return null; }); }
    @PostMapping("/kudos/{id}/react") public Map<String, Object> react(Authentication a, @PathVariable String id, @RequestBody Reaction r) { return run(() -> service.react(me(a), id, r.emoji())); }
    @GetMapping("/settings") public Map<String, Object> settings(Authentication a) { return run(() -> service.settings(me(a))); }
    @PutMapping("/settings") public Map<String, Object> enabled(Authentication a, @RequestBody Flag f) { return run(() -> service.setEnabled(me(a), f.value())); }
    @PutMapping("/me/opt-out") public Map<String, Object> optOut(Authentication a, @RequestBody Flag f) { return run(() -> service.setOptOut(me(a), f.value())); }

    @GetMapping("/contributions")
    public Map<String, Object> contributions(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        LocalDate end, start;
        try {
            end = to == null || to.isBlank() ? LocalDate.now() : LocalDate.parse(to);
            start = from == null || from.isBlank() ? end.minusDays(29) : LocalDate.parse(from);
        } catch (DateTimeParseException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dates must look like 2026-11-29"); }
        if (start.isAfter(end) || java.time.temporal.ChronoUnit.DAYS.between(start, end) > 366) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a range of a year or less");
        return run(() -> service.contributions(me(a), start, end));
    }
}
