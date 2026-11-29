package com.prowosma.backend.suggest;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** "Fill with AI" in the new task, project and goal forms. Returns only checked suggestions; the person decides what to keep. */
@RestController
@RequestMapping("/api/ai")
public class TaskSuggestionController {
    public record Request(String text, String description) {}

    private final TaskSuggestionService service;
    private final FormSuggestionService forms;
    public TaskSuggestionController(TaskSuggestionService service, FormSuggestionService forms) { this.service = service; this.forms = forms; }

    @PostMapping("/suggest-task")
    public Map<String, Object> suggest(@RequestBody Request r) {
        try { return service.suggest(r.text(), r.description()); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        catch (SecurityException e) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage()); }
    }

    @PostMapping("/suggest-project")
    public Map<String, Object> suggestProject(@RequestBody Request r) {
        try { return forms.suggestProject(r.text(), r.description()); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        catch (SecurityException e) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage()); }
    }

    @PostMapping("/suggest-goal")
    public Map<String, Object> suggestGoal(@RequestBody Request r) {
        try { return forms.suggestGoal(r.text(), r.description()); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        catch (SecurityException e) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, e.getMessage()); }
    }
}
