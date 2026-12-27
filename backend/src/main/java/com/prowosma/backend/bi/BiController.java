package com.prowosma.backend.bi;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/bi")
public class BiController {
    private final BusinessOverview bi;
    private final BiDashboards boards;
    private final BiJobs jobs;
    public BiController(BusinessOverview bi, BiDashboards boards, BiJobs jobs) { this.bi = bi; this.boards = boards; this.jobs = jobs; }

    @GetMapping("/overview") public List<Map<String, Object>> overview(Authentication a) { return bi.overview(a.getName()); }
    @GetMapping("/history") public List<Map<String, Object>> history(Authentication a, @RequestParam String metric) { return bi.history(a.getName(), metric); }
    @PutMapping("/thresholds") public Map<String, Object> set(Authentication a, @RequestBody Map<String, Object> b) { return bi.setThreshold(a.getName(), String.valueOf(b.get("metric")), String.valueOf(b.get("op")), b.get("value")); }
    @DeleteMapping("/thresholds") public ResponseEntity<Void> clear(Authentication a, @RequestParam String metric) { bi.clearThreshold(a.getName(), metric); return ResponseEntity.noContent().build(); }
    @GetMapping("/analysis") public Map<String, Object> analysis(Authentication a, @RequestParam String metric) { return bi.analysis(a.getName(), metric); }
    @GetMapping("/overview.pdf")
    public ResponseEntity<byte[]> pdf(Authentication a) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"business-overview.pdf\"").header("X-Content-Type-Options", "nosniff").body(bi.pdf(a.getName()));
    }
    @GetMapping("/subscription") public Map<String, Object> subscription(Authentication a) { return jobs.subscription(a.getName()); }
    @PutMapping("/subscription") public Map<String, Object> subscribe(Authentication a, @RequestBody Map<String, Object> b) { return jobs.subscribe(a.getName(), String.valueOf(b.get("frequency"))); }
    @DeleteMapping("/subscription") public ResponseEntity<Void> unsubscribe(Authentication a) { jobs.unsubscribe(a.getName()); return ResponseEntity.noContent().build(); }
    @GetMapping("/dashboards") public List<Map<String, Object>> dashboards(Authentication a) { return boards.list(a.getName()); }
    @PostMapping("/dashboards") public ResponseEntity<Map<String, Object>> addBoard(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(boards.create(a.getName(), b)); }
    @PutMapping("/dashboards/{id}") public Map<String, Object> editBoard(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return boards.update(a.getName(), id, b); }
    @DeleteMapping("/dashboards/{id}") public ResponseEntity<Void> delBoard(Authentication a, @PathVariable String id) { boards.remove(a.getName(), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/dashboards/{id}/run") public Map<String, Object> runBoard(Authentication a, @PathVariable String id) { return boards.run(a.getName(), id); }
    @GetMapping("/overview.csv")
    public ResponseEntity<byte[]> csv(Authentication a) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"business-overview.csv\"").header("X-Content-Type-Options", "nosniff").body(bi.csv(a.getName()).getBytes(StandardCharsets.UTF_8));
    }
}
