package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.payroll.HrStatExports;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** File layouts and the statutory return, challan and bank files made from them (PAY-020, 021, 027). Nothing is transmitted. */
@RestController
@RequestMapping("/api/hr/payroll/exports")
public class HrStatExportController {
    private final HrContext context;
    private final HrStatExports svc;

    public HrStatExportController(HrContext context, HrStatExports svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping("/fields") public Map<String, Object> fields(Authentication a) { return svc.fieldCatalogue(ctx(a)); }
    @GetMapping("/formats") public List<Map<String, Object>> formats(Authentication a) { return svc.formats(ctx(a)); }
    @PostMapping("/formats") public ResponseEntity<Map<String, Object>> addFormat(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addFormat(ctx(a), b)); }
    @PostMapping("/formats/{id}/sign-off") public Map<String, Object> signOff(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.signOff(ctx(a), id, b); }
    @GetMapping public List<Map<String, Object>> list(Authentication a) { return svc.exports(ctx(a)); }
    @PostMapping("/prepare") public ResponseEntity<Map<String, Object>> prepare(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.prepare(ctx(a), b)); }
    @GetMapping("/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PostMapping("/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.approve(ctx(a), id); }
    @PostMapping("/{id}/void") public Map<String, Object> voidIt(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.voidExport(ctx(a), id, b); }
    @GetMapping("/{id}/download") public ResponseEntity<byte[]> download(Authentication a, @PathVariable String id) {
        HrStatExports.Download d = svc.download(ctx(a), id);
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + d.name() + "\"").header("X-Content-SHA256", d.sha256()).contentType(MediaType.APPLICATION_OCTET_STREAM).body(d.bytes());
    }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
