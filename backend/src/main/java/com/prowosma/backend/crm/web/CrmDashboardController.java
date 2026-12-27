package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.app.CrmDashboards;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.CrmDashboard;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dashboards of saved reports, under /api/crm/dashboards. */
@RestController
@RequestMapping("/api/crm/dashboards")
public class CrmDashboardController {
    private final CrmContext context;
    private final CrmDashboards dashboards;
    public CrmDashboardController(CrmContext context, CrmDashboards dashboards) { this.context = context; this.dashboards = dashboards; }

    private CrmContext.Ctx ctx(Authentication a) {
        if (a == null) throw new CrmException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(a.getName());
    }

    @GetMapping public List<CrmDashboard> list(Authentication a) { return dashboards.list(ctx(a)); }
    @PostMapping public ResponseEntity<CrmDashboard> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(dashboards.create(ctx(a), b)); }
    @PatchMapping("/{id}") public CrmDashboard update(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return dashboards.update(ctx(a), id, b); }
    @DeleteMapping("/{id}") public ResponseEntity<Void> remove(Authentication a, @PathVariable String id) { dashboards.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/{id}/run") public Map<String, Object> run(Authentication a, @PathVariable String id) { return dashboards.run(ctx(a), id); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
