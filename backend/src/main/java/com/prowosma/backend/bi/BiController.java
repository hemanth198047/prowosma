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
    public BiController(BusinessOverview bi) { this.bi = bi; }

    @GetMapping("/overview") public List<Map<String, Object>> overview(Authentication a) { return bi.overview(a.getName()); }
    @GetMapping("/history") public List<Map<String, Object>> history(Authentication a, @RequestParam String metric) { return bi.history(a.getName(), metric); }
    @PutMapping("/thresholds") public Map<String, Object> set(Authentication a, @RequestBody Map<String, Object> b) { return bi.setThreshold(a.getName(), String.valueOf(b.get("metric")), String.valueOf(b.get("op")), b.get("value")); }
    @DeleteMapping("/thresholds") public ResponseEntity<Void> clear(Authentication a, @RequestParam String metric) { bi.clearThreshold(a.getName(), metric); return ResponseEntity.noContent().build(); }
    @GetMapping("/overview.csv")
    public ResponseEntity<byte[]> csv(Authentication a) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"business-overview.csv\"").header("X-Content-Type-Options", "nosniff").body(bi.csv(a.getName()).getBytes(StandardCharsets.UTF_8));
    }
}
