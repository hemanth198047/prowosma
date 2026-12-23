package com.prowosma.backend.hr.learn;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.learn.LearnModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Learning under /api/hr/learn. */
@RestController
@RequestMapping("/api/hr/learn")
public class LearnController {
    private final HrContext context; private final LearnService lms;
    public LearnController(HrContext context, LearnService lms) { this.context = context; this.lms = lms; }
    private HrContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }

    @GetMapping("/courses") public List<Map<String, Object>> catalog(Authentication a) { return lms.catalog(ctx(a)); }
    @PostMapping("/courses") public ResponseEntity<Course> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(lms.saveCourse(ctx(a), null, b)); }
    @GetMapping("/courses/{id}") public Map<String, Object> detail(Authentication a, @PathVariable String id) { return lms.courseDetail(ctx(a), id); }
    @PutMapping("/courses/{id}") public Course update(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return lms.saveCourse(ctx(a), id, b); }
    @PostMapping("/courses/{id}/status") public Course status(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return lms.setStatus(ctx(a), id, b.get("status")); }
    @PostMapping("/courses/{id}/enroll") public Map<String, Object> enroll(Authentication a, @PathVariable String id) { return lms.enrollSelf(ctx(a), id); }
    @PostMapping("/courses/{id}/assign") public Map<String, Object> assign(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return lms.assign(ctx(a), id, b); }
    @PostMapping("/courses/{id}/lessons/{lid}/done") public Map<String, Object> lessonDone(Authentication a, @PathVariable String id, @PathVariable String lid) { return lms.completeLesson(ctx(a), id, lid); }
    @PostMapping("/courses/{id}/quiz") public Map<String, Object> quiz(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return lms.submitQuiz(ctx(a), id, b); }
    @PostMapping("/courses/{id}/finish") public Map<String, Object> finish(Authentication a, @PathVariable String id) { return lms.finish(ctx(a), id); }
    @PostMapping("/courses/{id}/restart") public Map<String, Object> restart(Authentication a, @PathVariable String id) { return lms.restart(ctx(a), id); }
    @PostMapping("/courses/{id}/reset-attempts") public Map<String, Object> reset(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return lms.resetAttempts(ctx(a), id, b.get("employeeId")); }
    @GetMapping("/courses/{id}/dashboard") public Map<String, Object> dashboard(Authentication a, @PathVariable String id) { return lms.instructorDashboard(ctx(a), id); }
    @GetMapping("/courses/{id}/certificate") public Map<String, Object> certificate(Authentication a, @PathVariable String id, @RequestParam String employeeId) { return lms.certificate(ctx(a), id, employeeId); }
    @GetMapping("/mine") public List<Map<String, Object>> mine(Authentication a) { return lms.myLearning(ctx(a)); }
    @GetMapping("/compliance") public List<Map<String, Object>> compliance(Authentication a) { return lms.compliance(ctx(a)); }
    @GetMapping("/calendar") public List<Map<String, Object>> calendar(Authentication a, @RequestParam(defaultValue = "false") boolean all) { return lms.calendar(ctx(a), all); }
    @GetMapping("/paths") public List<Path> paths(Authentication a) { return lms.paths(ctx(a)); }
    @PostMapping("/paths") public ResponseEntity<Path> createPath(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(lms.savePath(ctx(a), b)); }
    @PostMapping("/paths/{id}/enroll") public Map<String, Object> enrollPath(Authentication a, @PathVariable String id) { return lms.enrollPath(ctx(a), id); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>(); body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
