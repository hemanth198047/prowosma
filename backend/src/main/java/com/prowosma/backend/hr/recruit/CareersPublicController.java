package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** The public careers page, under /api/public/careers. The private key in the path is the only credential; nothing but open jobs is shown. */
@RestController
@RequestMapping("/api/public/careers")
public class CareersPublicController {
    private final RecCareers careers;
    public CareersPublicController(RecCareers careers) { this.careers = careers; }

    @GetMapping("/{key}") public Map<String, Object> jobs(@PathVariable String key) { return careers.publicJobs(key); }
    @PostMapping("/{key}/jobs/{jobId}/apply") public ResponseEntity<Map<String, Object>> apply(@PathVariable String key, @PathVariable String jobId, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(careers.publicApply(key, jobId, b)); }

    @PostMapping(value = "/{key}/resume", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> resume(@PathVariable String key, @RequestPart("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException { return ResponseEntity.status(201).body(careers.publicResume(key, file.getOriginalFilename(), file.getBytes())); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
