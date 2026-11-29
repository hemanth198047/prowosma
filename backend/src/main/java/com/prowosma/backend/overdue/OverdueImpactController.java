package com.prowosma.backend.overdue;

import com.prowosma.backend.service.AiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.function.Supplier;

/** What is at stake in late work: the recorded facts, and optionally the AI's plain-language sentence for them. */
@RestController
@RequestMapping("/api/overdue")
public class OverdueImpactController {
    private final OverdueImpactService service;
    public OverdueImpactController(OverdueImpactService service) { this.service = service; }

    private static String me(Authentication a) { return a == null ? "" : a.getName(); }

    private static <T> T run(Supplier<T> s) {
        try { return s.get(); }
        catch (AiProblem e) { throw new ResponseStatusException("FAILED".equals(e.getKind()) ? HttpStatus.BAD_GATEWAY : HttpStatus.SERVICE_UNAVAILABLE, e.getMessage()); }
        catch (SecurityException e) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage()); }
    }

    /** scope=mine (default) or team (admins only; anyone else gets their own). */
    @GetMapping("/impact")
    public Map<String, Object> impact(@RequestParam(defaultValue = "mine") String scope, @RequestParam(defaultValue = "5") int limit, Authentication a) {
        return run(() -> service.impact(me(a), scope, limit));
    }

    /** Writes the missing AI sentences (the facts are always there without them) and returns the refreshed picture. */
    @PostMapping("/impact/explain")
    public Map<String, Object> explain(@RequestParam(defaultValue = "mine") String scope, @RequestParam(defaultValue = "5") int limit, Authentication a) {
        return run(() -> service.explain(me(a), scope, limit));
    }
}
