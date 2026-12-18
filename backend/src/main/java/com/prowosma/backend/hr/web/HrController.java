package com.prowosma.backend.hr.web;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrFeature;
import com.prowosma.backend.hr.app.HrService;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** REST API of HR core under /api/hr. The workspace comes from the session; bodies never carry it. */
@RestController
@RequestMapping("/api/hr")
public class HrController {
    private final HrContext context;
    private final HrFeature feature;
    private final WorkspaceContext workspace;
    private final HrService hr;

    public HrController(HrContext context, HrFeature feature, WorkspaceContext workspace, HrService hr) { this.context = context; this.feature = feature; this.workspace = workspace; this.hr = hr; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    /** Never 404s, so the app can decide whether to show the HR menu item. */
    @GetMapping("/status")
    public Map<String, Object> status(Authentication auth) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean on = feature.isOn(workspace.getWorkspaceId());
        out.put("enabled", on);
        if (on && auth != null) {
            try { HrContext.Ctx c = context.of(auth.getName()); out.put("allowed", true); out.put("admin", c.admin()); out.put("employeeId", c.employeeId()); }
            catch (HrException e) { out.put("allowed", false); out.put("reason", e.getMessage()); }
        }
        return out;
    }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return hr.me(ctx(a)); }

    @GetMapping("/departments") public List<Map<String, Object>> departments(Authentication a) { return hr.departments(ctx(a)); }
    @PostMapping("/departments") public ResponseEntity<Map<String, Object>> addDepartment(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.saveDepartment(ctx(a), null, b)); }
    @PutMapping("/departments/{id}") public Map<String, Object> editDepartment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.saveDepartment(ctx(a), id, b); }

    @GetMapping("/designations") public List<Map<String, Object>> designations(Authentication a) { return hr.designations(ctx(a)); }
    @PostMapping("/designations") public ResponseEntity<Map<String, Object>> addDesignation(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.saveDesignation(ctx(a), null, b)); }
    @PutMapping("/designations/{id}") public Map<String, Object> editDesignation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.saveDesignation(ctx(a), id, b); }

    @GetMapping("/employees")
    public Map<String, Object> employees(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String departmentId,
                                         @RequestParam(required = false) String status, @RequestParam(required = false) String managerId,
                                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return hr.list(ctx(a), q, departmentId, status, managerId, page, size);
    }
    @PostMapping("/employees") public ResponseEntity<Map<String, Object>> add(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.create(ctx(a), b)); }
    @GetMapping("/employees/{id}") public Map<String, Object> one(Authentication a, @PathVariable String id) { return hr.get(ctx(a), id); }
    @PutMapping("/employees/{id}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.update(ctx(a), id, b); }
    @PostMapping("/employees/{id}/confirm") public Map<String, Object> confirm(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return hr.confirm(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/employees/{id}/terminate") public Map<String, Object> terminate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.terminate(ctx(a), id, b); }
    @GetMapping("/employees/{id}/history") public List<Map<String, Object>> history(Authentication a, @PathVariable String id) { return hr.history(ctx(a), id); }

    @GetMapping("/org-chart") public Map<String, Object> chart(Authentication a) { return hr.orgChart(ctx(a)); }

    @GetMapping("/admins") public List<String> admins(Authentication a) { return hr.hrAdmins(ctx(a)); }
    @PutMapping("/admins") public Map<String, Object> admin(Authentication a, @RequestBody Map<String, Object> b) {
        hr.grantHrAdmin(ctx(a), b.get("email") == null ? null : String.valueOf(b.get("email")), Boolean.parseBoolean(String.valueOf(b.get("admin"))));
        return Map.of("ok", true);
    }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
