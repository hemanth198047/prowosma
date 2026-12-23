package com.prowosma.backend.uma.web;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Decision;
import com.prowosma.backend.model.RaidEntry;
import com.prowosma.backend.uma.app.UmaExporter;
import com.prowosma.backend.uma.app.UmaFollowThrough;
import com.prowosma.backend.uma.app.UmaService;
import com.prowosma.backend.uma.core.UmaException;
import com.prowosma.backend.uma.model.*;
import com.prowosma.backend.uma.provider.MeetingProviderAdapter;
import com.prowosma.backend.uma.provider.ProviderRegistry;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** Universal AI Meeting Assistant. Separate from /api/meeting-assistant (the existing feature), which is untouched. */
@RestController
@RequestMapping("/api/v2/meeting-assistant")
@Tag(name = "AI Meeting Assistant (v2)", description = "Recording/transcript/link based meeting intelligence; behind the universalMeetingAssistant flag")
public class UmaController {
    private final UmaService service;
    private final WorkspaceContext workspace;
    private final ProviderRegistry providers;
    private final UmaFollowThrough follow;

    public UmaController(UmaService service, WorkspaceContext workspace, ProviderRegistry providers, UmaFollowThrough follow) {
        this.service = service; this.workspace = workspace; this.providers = providers; this.follow = follow;
    }

    private UmaService.Ctx ctx(Authentication auth) {
        if (auth == null) throw new UmaException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return service.ctx(workspace.getWorkspaceId(), auth.getName());
    }

    private static Instant instant(String s) {
        if (s == null || s.isBlank()) return null;
        try { return Instant.parse(s); } catch (Exception e) {
            throw new UmaException(HttpStatus.BAD_REQUEST, "INVALID_DATE", "The meeting time isn't a valid date.");
        }
    }

    /** Whether the feature is on for this workspace. Never 404s, so the app can decide whether to show the menu item. */
    @GetMapping("/status")
    public Map<String, Object> status() { return service.readiness(workspace.getWorkspaceId()); }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(Authentication auth) { return service.dashboard(ctx(auth)); }

    @GetMapping("/providers")
    public List<Map<String, Object>> providerList(Authentication auth) {
        ctx(auth);
        List<Map<String, Object>> out = new ArrayList<>();
        for (MeetingProviderAdapter p : providers.all()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", p.id()); r.put("name", p.displayName()); r.put("hosts", p.hosts());
            r.put("capabilities", p.capabilities()); r.put("permissionsRequired", p.permissionsRequired());
            out.add(r);
        }
        return out;
    }

    @PostMapping("/detect-link")
    public Map<String, Object> detect(@RequestBody Map<String, String> body, Authentication auth) {
        ctx(auth);
        ProviderRegistry.Detected d = providers.detect(body.get("url"));
        return Map.of("provider", d.provider().id(), "name", d.provider().displayName(), "url", d.url(), "capabilities", d.provider().capabilities());
    }

    @org.springframework.beans.factory.annotation.Value("${app.uma.max-upload-mb:500}") private long maxUploadMb = 500;

    private StreamedUpload body(HttpServletRequest req, String fileName) throws IOException {
        if (req.getContentLengthLong() > maxUploadMb * 1024 * 1024)
            throw new UmaException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "That recording is larger than " + maxUploadMb + " MB.",
                    "Split it into parts, or export only the audio.");
        return StreamedUpload.read(req.getInputStream(), fileName, req.getContentType(), maxUploadMb * 1024 * 1024);
    }

    /** The recording is the raw request body (Content-Type = the audio type); details go in the query string. */
    @PostMapping("/meetings/recording")
    public ResponseEntity<UmaMeeting> upload(@RequestParam String fileName,
                                             @RequestParam(required = false) String title,
                                             @RequestParam(required = false) String projectId,
                                             @RequestParam(required = false) String meetingAt,
                                             @RequestParam(required = false) String timezone,
                                             @RequestParam(defaultValue = "false") boolean consent,
                                             HttpServletRequest request, Authentication auth) throws IOException {
        UmaService.Ctx c = ctx(auth);
        if (!consent) throw new UmaException(HttpStatus.BAD_REQUEST, "CONSENT_REQUIRED",
                "Please confirm that everyone in the meeting knew it was being recorded and transcribed.");
        try (StreamedUpload file = body(request, fileName)) {
            return ResponseEntity.status(HttpStatus.CREATED).body(service.uploadRecording(c, file, title, projectId, instant(meetingAt), timezone, true));
        }
    }

    @PostMapping(value = "/meetings/transcript", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UmaMeeting> importFile(@RequestParam(value = "file", required = false) MultipartFile file,
                                                 @RequestParam(required = false) String text,
                                                 @RequestParam(required = false) String title,
                                                 @RequestParam(required = false) String projectId,
                                                 @RequestParam(required = false) String meetingAt,
                                                 @RequestParam(required = false) String timezone,
                                                 Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.importTranscript(ctx(auth), text, file, title, projectId, instant(meetingAt), timezone));
    }

    public record TranscriptBody(String text, String title, String projectId, String meetingAt, String timezone) {}

    @PostMapping(value = "/meetings/transcript", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UmaMeeting> importText(@RequestBody TranscriptBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.importTranscript(ctx(auth), b.text(), null, b.title(), b.projectId(), instant(b.meetingAt()), b.timezone()));
    }

    public record LinkBody(String url, String title, String projectId, String meetingAt, String timezone, Boolean autoFireflies, Integer durationMinutes) {}

    @PostMapping("/meetings/link")
    public ResponseEntity<UmaMeeting> link(@RequestBody LinkBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.registerLink(ctx(auth), b.url(), b.title(), b.projectId(), instant(b.meetingAt()),
                b.timezone(), Boolean.TRUE.equals(b.autoFireflies()), b.durationMinutes()));
    }

    public record ScheduleBody(String title, String start, Integer durationMinutes, String timezone, List<String> attendees, String description,
                               String projectId, Boolean autoFireflies, String platform, String repeat, Integer occurrences) {}

    /** Creates a Google Meet (Google Calendar) or Teams (Outlook) meeting and invites the attendees. */
    @PostMapping("/meetings/schedule")
    public ResponseEntity<UmaMeeting> schedule(@RequestBody ScheduleBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.scheduleMeeting(ctx(auth), b.title(), instant(b.start()), b.durationMinutes(),
                b.timezone(), b.attendees(), b.description(), b.projectId(), Boolean.TRUE.equals(b.autoFireflies()), b.platform(), b.repeat(), b.occurrences()));
    }

    /** What is on the caller's Google Calendar between from and to (ISO instants). */
    @GetMapping("/google-calendar/events")
    public List<Map<String, Object>> googleCalendarEvents(@RequestParam String from, @RequestParam String to, Authentication auth) {
        return service.googleCalendarEvents(ctx(auth), instant(from), instant(to));
    }

    public record ResendBody(List<String> emails) {}

    /** Sends the invitation again to the people on a scheduled meeting (adds them to the Google event if they are missing from it). */
    @PostMapping("/meetings/{id}/resend-invites")
    public Map<String, Object> resendInvites(@PathVariable String id, @RequestBody(required = false) ResendBody b, Authentication auth) {
        return service.resendInvites(ctx(auth), id, b == null ? null : b.emails());
    }

    public record InstantBody(String title, Integer durationMinutes, String timezone, List<String> attendees, String projectId, Boolean autoFireflies, String platform) {}

    /** "Meet now": a Google Meet starting right away, with invitations and the same automation as a scheduled meeting. */
    @PostMapping("/meetings/instant")
    public ResponseEntity<UmaMeeting> instant(@RequestBody InstantBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.instantMeeting(ctx(auth), b.title(), b.durationMinutes(), b.timezone(),
                b.attendees(), b.projectId(), Boolean.TRUE.equals(b.autoFireflies()), b.platform()));
    }

    public record AutomationBody(Boolean autoFireflies) {}

    @PutMapping("/meetings/{id}/automation")
    public UmaMeeting automation(@PathVariable String id, @RequestBody AutomationBody b, Authentication auth) {
        return service.setAutoFireflies(ctx(auth), id, Boolean.TRUE.equals(b.autoFireflies()));
    }

    @GetMapping("/meetings/{id}")
    public Map<String, Object> get(@PathVariable String id, Authentication auth) { return service.detail(ctx(auth), id); }

    /** Talk time per speaker, questions raised, the longest uninterrupted stretch and, when a rate is given, the meeting's cost. */
    @GetMapping("/meetings/{id}/stats")
    public com.prowosma.backend.uma.app.UmaStats.Stats stats(@PathVariable String id, @RequestParam(required = false) java.math.BigDecimal hourlyRate, Authentication auth) { return service.stats(ctx(auth), id, hourlyRate); }

    @PostMapping("/meetings/{id}/recording")
    public UmaMeeting addRecording(@PathVariable String id, @RequestParam String fileName,
                                   @RequestParam(defaultValue = "false") boolean consent,
                                   HttpServletRequest request, Authentication auth) throws IOException {
        UmaService.Ctx c = ctx(auth);
        if (!consent) throw new UmaException(HttpStatus.BAD_REQUEST, "CONSENT_REQUIRED",
                "Please confirm that everyone in the meeting knew it was being recorded and transcribed.");
        try (StreamedUpload file = body(request, fileName)) {
            return service.addRecording(c, id, file, true);
        }
    }

    @PostMapping(value = "/meetings/{id}/transcript", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UmaMeeting attachFile(@PathVariable String id, @RequestParam(value = "file", required = false) MultipartFile file,
                                 @RequestParam(required = false) String text, Authentication auth) {
        return service.attachTranscript(ctx(auth), id, text, file);
    }

    @PostMapping(value = "/meetings/{id}/transcript", consumes = MediaType.APPLICATION_JSON_VALUE)
    public UmaMeeting attachText(@PathVariable String id, @RequestBody TranscriptBody b, Authentication auth) {
        return service.attachTranscript(ctx(auth), id, b.text(), null);
    }

    // ── browser capture ──
    public record CaptureBody(String meetingId, String title, String projectId, String meetingAt, String timezone, boolean consent) {}

    @PostMapping("/meetings/capture")
    public ResponseEntity<UmaMeeting> startCapture(@RequestBody CaptureBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.startCapture(ctx(auth), b.meetingId(), b.title(), b.projectId(),
                instant(b.meetingAt()), b.timezone(), b.consent()));
    }

    /** One short piece of recorded audio, as the raw request body. */
    @PutMapping("/meetings/{id}/capture/{track}/{seq}")
    public Map<String, Object> capturePiece(@PathVariable String id, @PathVariable String track, @PathVariable int seq,
                                            @RequestParam(defaultValue = "0") long startMs, @RequestParam(defaultValue = "0") long durationMs,
                                            HttpServletRequest request, Authentication auth) throws IOException {
        UmaService.Ctx c = ctx(auth);
        if (request.getContentLengthLong() > UmaService.MAX_PIECE_BYTES)
            throw new UmaException(HttpStatus.CONTENT_TOO_LARGE, "PIECE_TOO_LARGE", "That piece of audio is too large.");
        byte[] audio = request.getInputStream().readNBytes((int) UmaService.MAX_PIECE_BYTES + 1);
        return service.capturePiece(c, id, track, seq, startMs, durationMs, audio);
    }

    @PostMapping("/meetings/{id}/capture/finish")
    public UmaMeeting finishCapture(@PathVariable String id, Authentication auth) { return service.finishCapture(ctx(auth), id); }

    // ── Fireflies ──
    @GetMapping("/connections/fireflies")
    public Map<String, Object> firefliesStatus(Authentication auth) { return service.firefliesStatus(ctx(auth)); }

    public record KeyBody(String apiKey) {}

    @PutMapping("/connections/fireflies")
    public Map<String, Object> saveFireflies(@RequestBody KeyBody b, Authentication auth) { return service.saveFirefliesKey(ctx(auth), b.apiKey()); }

    @DeleteMapping("/connections/fireflies")
    public Map<String, Object> removeFireflies(Authentication auth) { return service.removeFirefliesKey(ctx(auth)); }

    @GetMapping("/fireflies/recent")
    public List<Map<String, Object>> firefliesRecent(Authentication auth) { return service.firefliesRecent(ctx(auth)); }

    public record FirefliesImportBody(String transcriptId, String projectId) {}

    @PostMapping("/meetings/fireflies")
    public ResponseEntity<UmaMeeting> importFireflies(@RequestBody FirefliesImportBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.importFromFireflies(ctx(auth), b.transcriptId(), b.projectId()));
    }

    @PostMapping("/meetings/{id}/fireflies/notetaker")
    public UmaMeeting sendNotetaker(@PathVariable String id, Authentication auth) { return service.sendFirefliesNotetaker(ctx(auth), id); }

    // ── Google Meet ──
    @GetMapping("/connections/google")
    public Map<String, Object> googleStatus(Authentication auth) { return service.googleStatus(ctx(auth)); }

    @PostMapping("/connections/google/authorize")
    public Map<String, Object> googleAuthorize(Authentication auth) { return service.googleAuthorize(ctx(auth)); }

    public record GoogleCompleteBody(String code, String state) {}

    @PostMapping("/connections/google/complete")
    public Map<String, Object> googleComplete(@RequestBody GoogleCompleteBody b, Authentication auth) { return service.googleComplete(ctx(auth), b.code(), b.state()); }

    public record PreferencesBody(Boolean autoImportCalendar, Boolean autoFireflies) {}

    @PutMapping("/connections/google/preferences")
    public Map<String, Object> googlePreferences(@RequestBody PreferencesBody b, Authentication auth) {
        return service.googlePreferences(ctx(auth), b.autoImportCalendar(), b.autoFireflies());
    }

    @PostMapping("/connections/google/sync")
    public Map<String, Object> syncCalendar(Authentication auth) { return service.syncCalendarNow(ctx(auth)); }

    @DeleteMapping("/connections/google")
    public Map<String, Object> googleDisconnect(Authentication auth) { return service.googleDisconnect(ctx(auth)); }

    // ── Microsoft 365 / Teams ──
    @GetMapping("/connections/microsoft")
    public Map<String, Object> microsoftStatus(Authentication auth) { return service.microsoftStatus(ctx(auth)); }

    @PostMapping("/connections/microsoft/authorize")
    public Map<String, Object> microsoftAuthorize(Authentication auth) { return service.microsoftAuthorize(ctx(auth)); }

    @PostMapping("/connections/microsoft/complete")
    public Map<String, Object> microsoftComplete(@RequestBody GoogleCompleteBody b, Authentication auth) { return service.microsoftComplete(ctx(auth), b.code(), b.state()); }

    @DeleteMapping("/connections/microsoft")
    public Map<String, Object> microsoftDisconnect(Authentication auth) { return service.microsoftDisconnect(ctx(auth)); }

    @PostMapping("/meetings/{id}/google/fetch")
    public UmaMeeting fetchGoogle(@PathVariable String id, Authentication auth) { return service.fetchFromGoogle(ctx(auth), id); }

    @PostMapping("/meetings/{id}/check")
    public Map<String, Object> checkNow(@PathVariable String id, Authentication auth) { return service.checkNow(ctx(auth), id); }

    @PostMapping("/meetings/{id}/retry") public UmaMeeting retry(@PathVariable String id, Authentication auth) { return service.retry(ctx(auth), id); }
    @PostMapping("/meetings/{id}/regenerate") public UmaMeeting regenerate(@PathVariable String id, Authentication auth) { return service.regenerate(ctx(auth), id); }
    /** The person pressed Join in Prowosma: make sure Fireflies' notetaker is on its way (unless it was switched off for this meeting). */
    @PostMapping("/meetings/{id}/started") public UmaMeeting started(@PathVariable String id, Authentication auth) { return service.startedFromProwosma(ctx(auth), id); }
    @PostMapping("/meetings/{id}/stop") public UmaMeeting stop(@PathVariable String id, Authentication auth) { return service.stop(ctx(auth), id); }
    @PostMapping("/meetings/{id}/cancel") public UmaMeeting cancel(@PathVariable String id, Authentication auth) { return service.cancel(ctx(auth), id); }
    public record DetailsBody(String start, Integer durationMinutes, String meetingUrl) {}
    public record CloseBody(String reason) {}
    /** "It happened at another time or on another link": change the time, length or link and look again. */
    @PutMapping("/meetings/{id}/details")
    public UmaMeeting details(@PathVariable String id, @RequestBody DetailsBody b, Authentication auth) {
        return service.changeDetails(ctx(auth), id, b.start() == null || b.start().isBlank() ? null : instant(b.start()), b.durationMinutes(), b.meetingUrl());
    }
    /** Close a meeting by hand: NOT_HELD (didn't take place) or NO_RECORD (took place, nothing to process). */
    @PostMapping("/meetings/{id}/close")
    public UmaMeeting close(@PathVariable String id, @RequestBody CloseBody b, Authentication auth) { return service.close(ctx(auth), id, b.reason()); }
    /** Cancels this meeting and every later one of its repeating series that is still waiting (Google Calendar is left alone). */
    @PostMapping("/meetings/{id}/series/cancel")
    public java.util.Map<String, Object> cancelSeries(@PathVariable String id, Authentication auth) { return java.util.Map.of("cancelled", service.cancelSeries(ctx(auth), id)); }
    public record ProjectLinkBody(String projectId, Boolean wholeSeries) {}
    /** Link a meeting (and optionally its whole repeating series) to a project, or unlink it. */
    @PutMapping("/meetings/{id}/project")
    public UmaMeeting linkProject(@PathVariable String id, @RequestBody ProjectLinkBody b, Authentication auth) {
        return service.setProject(ctx(auth), id, b.projectId(), Boolean.TRUE.equals(b.wholeSeries()));
    }
    @PostMapping("/meetings/{id}/reopen") public UmaMeeting reopen(@PathVariable String id, Authentication auth) { return service.reopen(ctx(auth), id); }
    @PostMapping("/meetings/{id}/complete") public UmaMeeting complete(@PathVariable String id, Authentication auth) { return service.complete(ctx(auth), id); }

    @DeleteMapping("/meetings/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, Authentication auth) {
        service.delete(ctx(auth), id);
        return ResponseEntity.noContent().build();
    }

    public record ShareBody(String visibility, List<String> sharedWith) {}

    @PutMapping("/meetings/{id}/sharing")
    public UmaMeeting share(@PathVariable String id, @RequestBody ShareBody b, Authentication auth) {
        return service.share(ctx(auth), id, b.visibility(), b.sharedWith());
    }

    public record SegmentBody(String text, String speaker) {}

    @PatchMapping("/meetings/{id}/segments/{seq}")
    public UmaSegment editSegment(@PathVariable String id, @PathVariable int seq, @RequestBody SegmentBody b, Authentication auth) {
        return service.editSegment(ctx(auth), id, seq, b.text(), b.speaker());
    }

    @PatchMapping("/meetings/{id}/actions/{actionId}")
    public UmaInsights.ActionItem editAction(@PathVariable String id, @PathVariable String actionId, @RequestBody Map<String, Object> patch, Authentication auth) {
        return service.editAction(ctx(auth), id, actionId, patch);
    }

    @PostMapping("/meetings/{id}/actions/{actionId}/approve")
    public UmaInsights.ActionItem approve(@PathVariable String id, @PathVariable String actionId, Authentication auth) {
        return service.approve(ctx(auth), id, List.of(actionId)).get(0);
    }

    @PostMapping("/meetings/{id}/actions/{actionId}/reject")
    public UmaInsights.ActionItem reject(@PathVariable String id, @PathVariable String actionId, Authentication auth) {
        return service.reject(ctx(auth), id, actionId);
    }

    public record BulkBody(List<String> actionIds) {}

    @PostMapping("/meetings/{id}/actions/approve")
    public List<UmaInsights.ActionItem> approveMany(@PathVariable String id, @RequestBody BulkBody b, Authentication auth) {
        if (b.actionIds() == null || b.actionIds().isEmpty()) throw new UmaException(HttpStatus.BAD_REQUEST, "NOTHING_SELECTED", "Choose at least one action item.");
        if (b.actionIds().size() > 100) throw new UmaException(HttpStatus.BAD_REQUEST, "TOO_MANY", "Approve at most 100 items at once.");
        return service.approve(ctx(auth), id, b.actionIds());
    }

    public record AskBody(String question) {}

    public record ProjectDecision(String projectId) {}

    @PostMapping("/meetings/{id}/projects/{itemId}/{op}")
    public UmaInsights.ProjectItem projectDecision(@PathVariable String id, @PathVariable String itemId, @PathVariable String op,
                                                   @RequestBody(required = false) ProjectDecision body, Authentication auth) {
        return service.projectDecision(ctx(auth), id, itemId, op, body == null ? null : body.projectId());
    }

    @GetMapping("/settings/automation")
    public Map<String, Object> automationSettings(Authentication auth) { return service.automationSettings(ctx(auth)); }

    @PutMapping("/settings/automation")
    public Map<String, Object> saveAutomation(@RequestBody Map<String, Object> body, Authentication auth) { return service.saveWorkspaceAutomation(ctx(auth), body); }

    @PutMapping("/settings/me")
    public Map<String, Object> saveMine(@RequestBody Map<String, Object> body, Authentication auth) { return service.saveMyPreferences(ctx(auth), body); }

    public record DeleteManyBody(List<String> ids) {}

    @PostMapping("/meetings/delete")
    public Map<String, Object> deleteMany(@RequestBody DeleteManyBody b, Authentication auth) { return service.deleteMany(ctx(auth), b.ids()); }

    /** GET counts (for the confirmation), POST deletes: the person's meetings older than olderThanDays (0 = all that already happened). */
    @GetMapping("/meetings/cleanup")
    public Map<String, Object> cleanupPreview(@RequestParam(defaultValue = "15") int olderThanDays, Authentication auth) {
        return service.clearOld(ctx(auth), olderThanDays, false);
    }

    @PostMapping("/meetings/cleanup")
    public Map<String, Object> cleanup(@RequestParam(defaultValue = "15") int olderThanDays, Authentication auth) {
        return service.clearOld(ctx(auth), olderThanDays, true);
    }

    @PostMapping("/meetings/{id}/ask")
    public UmaQuestion ask(@PathVariable String id, @RequestBody AskBody b, Authentication auth) {
        return service.ask(ctx(auth), id, b.question());
    }

    @GetMapping("/meetings/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable String id, @RequestParam(defaultValue = "md") String format, Authentication auth) {
        UmaExporter.Export e = service.export(ctx(auth), id, format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(e.fileName()).build().toString())
                .header(HttpHeaders.CONTENT_TYPE, e.contentType())
                .body(e.bytes());
    }

    @GetMapping("/meetings/{id}/audit")
    public List<UmaAuditEvent> audit(@PathVariable String id, Authentication auth) { return service.audit(ctx(auth), id); }

    // ── Merged from Meetings (notes) and the first Meeting Assistant ──

    public record NotesBody(String title, String meetingAt, String timezone, String projectId, String meetingType,
                            List<String> attendees, String agenda, String notes) {}

    /** A meeting from notes typed by hand (agenda + notes); summarised like an imported transcript. */
    @PostMapping("/meetings/notes")
    public ResponseEntity<UmaMeeting> notes(@RequestBody NotesBody b, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(follow.createFromNotes(ctx(auth), b.title(), instant(b.meetingAt()), b.timezone(),
                b.projectId(), b.meetingType(), b.attendees(), b.agenda(), b.notes()));
    }

    public record SummaryBody(String summary) {}

    @PutMapping("/meetings/{id}/summary")
    public UmaInsights editSummary(@PathVariable String id, @RequestBody SummaryBody b, Authentication auth) {
        return follow.editSummary(ctx(auth), id, b.summary());
    }

    @PostMapping("/meetings/{id}/summary/versions/{number}/restore")
    public UmaInsights restoreSummary(@PathVariable String id, @PathVariable int number, Authentication auth) {
        return follow.restoreSummary(ctx(auth), id, number);
    }

    public record LogBody(String projectId, String impact) {}

    @PostMapping("/meetings/{id}/decisions/{decisionId}/log")
    public Decision logDecision(@PathVariable String id, @PathVariable String decisionId, @RequestBody(required = false) LogBody b, Authentication auth) {
        return follow.logDecision(ctx(auth), id, decisionId, b == null ? null : b.projectId());
    }

    @PostMapping("/meetings/{id}/risks/{findingId}/raid")
    public RaidEntry logRisk(@PathVariable String id, @PathVariable String findingId, @RequestBody(required = false) LogBody b, Authentication auth) {
        return follow.logRisk(ctx(auth), id, findingId, b == null ? null : b.projectId(), b == null ? null : b.impact());
    }

    @GetMapping("/meetings/{id}/actions/{actionId}/similar")
    public List<Map<String, Object>> similar(@PathVariable String id, @PathVariable String actionId, Authentication auth) {
        return follow.similarTasks(ctx(auth), id, actionId);
    }

    public record LinkTaskBody(String taskId) {}

    @PostMapping("/meetings/{id}/actions/{actionId}/link")
    public UmaInsights.ActionItem linkTask(@PathVariable String id, @PathVariable String actionId, @RequestBody LinkTaskBody b, Authentication auth) {
        return follow.linkToTask(ctx(auth), id, actionId, b.taskId());
    }

    @GetMapping("/meetings/{id}/continuity")
    public Map<String, Object> continuity(@PathVariable String id, Authentication auth) { return follow.continuity(ctx(auth), id); }

    /** "Where do we stand" for a project before a meeting. */
    /** The ready-made brief for the next meeting (or the named one). */
    @GetMapping("/brief")
    public Map<String, Object> brief(@RequestParam(required = false) String meetingId, Authentication auth) { return follow.brief(ctx(auth), meetingId); }
    @GetMapping("/prepare")
    public Map<String, Object> prepare(@RequestParam(required = false) String projectId, Authentication auth) { return follow.prepare(ctx(auth), projectId); }

    /** Action items that still need someone, across every meeting the person may see. */
    @GetMapping("/actions")
    public List<Map<String, Object>> openActions(@RequestParam(required = false) String projectId, @RequestParam(defaultValue = "100") int limit, Authentication auth) {
        return follow.openActions(ctx(auth), projectId, limit);
    }

    @GetMapping("/meetings")
    public List<Map<String, Object>> forProject(@RequestParam String projectId, @RequestParam(defaultValue = "10") int limit, Authentication auth) {
        return follow.forProject(ctx(auth), projectId, limit);
    }

    @GetMapping("/trends")
    public List<Map<String, Object>> trends(@RequestParam(defaultValue = "30") int days, Authentication auth) { return follow.trends(ctx(auth), days); }

    @ExceptionHandler(UmaException.class)
    public ResponseEntity<Map<String, Object>> onUma(UmaException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode());
        body.put("message", e.getMessage());
        if (e.getRecovery() != null) body.put("recovery", e.getRecovery());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
