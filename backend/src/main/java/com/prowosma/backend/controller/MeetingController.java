package com.prowosma.backend.controller;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Meeting;
import com.prowosma.backend.model.Meeting.ActionItem;
import com.prowosma.backend.model.MeetingActionItem;
import com.prowosma.backend.model.RaidEntry;
import com.prowosma.backend.model.Decision;
import com.prowosma.backend.repository.MeetingRepository;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.prowosma.backend.util.PagedResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import com.prowosma.backend.util.PagedResponse;
import java.util.*;

@RestController
@RequestMapping("/api/meetings")
@Tag(name = "Meetings", description = "Meeting notes and scheduling")
@RequiredArgsConstructor
public class MeetingController {

    private final MeetingRepository meetingRepository;
    private final WorkspaceContext  workspaceContext;
    private final com.prowosma.backend.service.MeetingService meetingService;
    private final com.prowosma.backend.service.MeetingContinuityService continuityService;
    private final com.prowosma.backend.service.MeetingActionItemService actionItemService;
    private final com.prowosma.backend.repository.RaidRepository raidRepository;
    private final com.prowosma.backend.repository.DecisionRepository decisionRepository;
    private final com.prowosma.backend.service.AvailabilityService availabilityService;
    private final com.prowosma.backend.service.MeetingNotifier meetingNotifier;
    private final com.prowosma.backend.service.OwnershipService ownershipService;

    @GetMapping
    public PagedResponse<Meeting> getAll(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "50") int size) {
        String wsId = workspaceContext.getWorkspaceId();
        // Calendar range query: every meeting starting in [from, to], unpaged
        // apart from a hard cap, oldest first. Times are UTC.
        if (from != null && to != null) {
            LocalDateTime fromDt = parseUtc(from);
            LocalDateTime toDt   = parseUtc(to);
            if (fromDt == null || toDt == null || toDt.isBefore(fromDt))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid from/to range");
            if (java.time.Duration.between(fromDt, toDt).toDays() > 62)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Range may span at most 62 days");
            List<Meeting> inRange = meetingRepository
                .findByWorkspaceIdAndMeetingDateBetweenOrderByMeetingDateAsc(wsId, fromDt, toDt);
            return PagedResponse.ofList(inRange, 0, Math.max(inRange.size(), 1));
        }
        org.springframework.data.domain.PageRequest pr =
            org.springframework.data.domain.PageRequest.of(page, Math.min(size, 200),
                org.springframework.data.domain.Sort.by("meetingDate").descending());
        if (q != null)
            return PagedResponse.ofList(
                meetingRepository.findByWorkspaceIdAndTitleContainingIgnoreCaseOrderByMeetingDateDesc(wsId, q),
                page, Math.min(size, 200));
        if (status != null)
            return PagedResponse.ofList(
                meetingRepository.findByWorkspaceIdAndStatusOrderByMeetingDateDesc(wsId, status),
                page, Math.min(size, 200));
        return PagedResponse.of(meetingRepository.findByWorkspaceId(wsId, pr));
    }

    /**
     * Scheduling assistant free/busy: for each email, when they're already in a meeting between
     * from and to (UTC; at most 14 days). Times only, never titles. excludeId leaves out the meeting
     * being edited.
     */
    @GetMapping("/availability")
    public List<Map<String, Object>> availability(@RequestParam List<String> emails,
                                                  @RequestParam String from,
                                                  @RequestParam String to,
                                                  @RequestParam(required = false) String excludeId) {
        return availabilityService.availability(emails, parseUtc(from), parseUtc(to), excludeId);
    }

    @GetMapping("/{id}")
    public Meeting getById(@PathVariable String id) {
        return meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
    }

    @PostMapping
    public Meeting create(@RequestBody Meeting meeting, @RequestParam(required = false) String repeat, @RequestParam(required = false) Integer count, @RequestParam(required = false) String until, Authentication auth) {
        meeting.setWorkspaceId(workspaceContext.getWorkspaceId());
        meeting.setStatus("SCHEDULED");
        meeting.setTimezone(cleanZone(meeting.getTimezone()));
        if (meeting.getActionItems() == null) meeting.setActionItems(new ArrayList<>());
        meeting.setAttendees(cleanAttendees(meeting.getAttendees()));
        if (repeat != null && !repeat.isBlank()) return createSeries(meeting, repeat.trim().toUpperCase(java.util.Locale.ROOT), count == null ? 0 : count, until, auth.getName());
        Meeting saved = meetingService.create(meeting, auth.getName());
        meetingNotifier.invite(saved, com.prowosma.backend.service.MeetingNotifier.newlyAdded(List.of(), saved.getAttendees()), auth.getName());
        return saved;
    }

    /** A repeating meeting: one meeting per occurrence, all sharing a series id, each invited like any other. Answers the first occurrence. */
    private Meeting createSeries(Meeting first, String frequency, int count, String until, String actor) {
        if (first.getMeetingDate() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A repeating meeting needs a start date and time.");
        List<LocalDateTime> dates;
        try {
            dates = until == null || until.isBlank()
                    ? com.prowosma.backend.service.MeetingRecurrence.occurrences(first.getMeetingDate(), first.getTimezone(), frequency, count)
                    : com.prowosma.backend.service.MeetingRecurrence.occurrencesUntil(first.getMeetingDate(), first.getTimezone(), frequency, java.time.LocalDate.parse(until.trim()));
        } catch (java.time.format.DateTimeParseException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end date is not a date (use yyyy-mm-dd)."); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        String seriesId = java.util.UUID.randomUUID().toString();
        Meeting head = null;
        for (int i = 0; i < dates.size(); i++) {
            Meeting m = i == 0 ? first : copyForSeries(first);
            m.setMeetingDate(dates.get(i)); m.setSeriesId(seriesId); m.setSeriesIndex(i + 1); m.setSeriesCount(dates.size()); m.setSeriesFrequency(frequency);
            Meeting saved = meetingService.create(m, actor);
            meetingNotifier.invite(saved, com.prowosma.backend.service.MeetingNotifier.newlyAdded(List.of(), saved.getAttendees()), actor);
            if (head == null) head = saved;
        }
        return head;
    }

    private Meeting ownMeeting(String id, Authentication auth) {
        Meeting m = meetingRepository.findById(id).filter(x -> java.util.Objects.equals(x.getWorkspaceId(), workspaceContext.getWorkspaceId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        if (auth == null || !ownershipService.canModify(auth.getName(), m.getCreatedBy()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the person who made this meeting, or an admin, can make it repeat.");
        return m;
    }

    /**
     * Makes a meeting that already exists repeat: it becomes meeting 1 of a new series and the later ones are created after it.
     * Meetings that were typed in one by one earlier cannot be recognised as a series, so this is how they are turned into one.
     */
    @PostMapping("/{id}/repeat")
    public Meeting makeRepeat(@PathVariable String id, @RequestParam String repeat, @RequestParam(required = false) Integer count, @RequestParam(required = false) String until, Authentication auth) {
        Meeting m = ownMeeting(id, auth);
        if (m.getSeriesId() != null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This meeting already belongs to a repeating series. Use \"add more meetings\" to carry it on.");
        if (m.getMeetingDate() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The meeting has no start time.");
        String frequency = repeat.trim().toUpperCase(java.util.Locale.ROOT);
        List<LocalDateTime> dates;
        try {
            dates = until == null || until.isBlank()
                    ? com.prowosma.backend.service.MeetingRecurrence.occurrences(m.getMeetingDate(), m.getTimezone(), frequency, count == null ? 0 : count)
                    : com.prowosma.backend.service.MeetingRecurrence.occurrencesUntil(m.getMeetingDate(), m.getTimezone(), frequency, java.time.LocalDate.parse(until.trim()));
        } catch (java.time.format.DateTimeParseException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end date is not a date (use yyyy-mm-dd)."); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        String seriesId = java.util.UUID.randomUUID().toString();
        m.setSeriesId(seriesId); m.setSeriesIndex(1); m.setSeriesCount(dates.size()); m.setSeriesFrequency(frequency); m.setUpdatedAt(LocalDateTime.now());
        Meeting head = meetingRepository.save(m);
        for (int i = 1; i < dates.size(); i++) addOccurrence(head, dates.get(i), i + 1, dates.size(), auth.getName());
        return head;
    }

    /** Carries a series on: {@code count} more meetings after its last one, on the same pattern, copied from the last meeting. */
    @PostMapping("/{id}/extend")
    public Meeting extend(@PathVariable String id, @RequestParam int count, Authentication auth) {
        Meeting m = ownMeeting(id, auth);
        if (m.getSeriesId() == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This meeting is not part of a repeating series.");
        List<Meeting> all = meetingRepository.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(m.getWorkspaceId(), m.getSeriesId());
        Meeting first = all.get(0), last = all.get(all.size() - 1);
        int total = all.size();
        if (count < 1 || total + count > com.prowosma.backend.service.MeetingRecurrence.MAX_SERIES)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A series can hold at most " + com.prowosma.backend.service.MeetingRecurrence.MAX_SERIES + " meetings; this one has " + total + ".");
        // Carried on from the last meeting, so a series that was moved with "this and following" carries on from where it now is.
        List<LocalDateTime> next = com.prowosma.backend.service.MeetingRecurrence.range(last.getMeetingDate(), last.getTimezone(), first.getSeriesFrequency(), 1, 1 + count);
        for (int i = 0; i < count; i++) addOccurrence(last, next.get(i), total + i + 1, total + count, auth.getName());
        for (Meeting x : all) { x.setSeriesCount(total + count); meetingRepository.save(x); }
        return meetingRepository.findById(m.getId()).orElse(m);
    }

    private void addOccurrence(Meeting from, LocalDateTime when, int index, int total, String actor) {
        Meeting c = copyForSeries(from);
        c.setMeetingDate(when); c.setSeriesId(from.getSeriesId()); c.setSeriesIndex(index); c.setSeriesCount(total); c.setSeriesFrequency(from.getSeriesFrequency());
        Meeting saved = meetingService.create(c, actor);
        meetingNotifier.invite(saved, com.prowosma.backend.service.MeetingNotifier.newlyAdded(List.of(), saved.getAttendees()), actor);
    }

    private static Meeting copyForSeries(Meeting s) {
        Meeting m = new Meeting();
        m.setWorkspaceId(s.getWorkspaceId()); m.setTitle(s.getTitle()); m.setDescription(s.getDescription()); m.setAgenda(s.getAgenda()); m.setStatus("SCHEDULED");
        m.setProjectId(s.getProjectId()); m.setDurationMins(s.getDurationMins()); m.setLocation(s.getLocation()); m.setTimezone(s.getTimezone()); m.setMeetingType(s.getMeetingType());
        m.setAttendees(new ArrayList<>(s.getAttendees() == null ? List.of() : s.getAttendees())); m.setActionItems(new ArrayList<>());
        return m;
    }

    /** Reads the attendee list however it was typed (commas, semicolons, new lines, "Name <a@b.com>"); an entry with no address in it is refused, not silently kept. */
    static List<String> cleanAttendees(List<String> raw) {
        var parsed = com.prowosma.backend.service.MeetingNotifier.parseAddresses(raw);
        if (!parsed.rejected().isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "These attendees have no email address, so they could not be invited: " + String.join(", ", parsed.rejected()));
        return new ArrayList<>(parsed.addresses());
    }

    @PutMapping("/{id}")
    public Meeting update(@PathVariable String id, @RequestBody Map<String, Object> patch, @RequestParam(required = false) String scope, Authentication auth) {
        List<String> attendeesBefore = new ArrayList<>();
        LocalDateTime[] dateBeforeHolder = new LocalDateTime[1];
        Meeting updated = meetingRepository.findById(id).map(m -> {
            if (m.getAttendees() != null) attendeesBefore.addAll(m.getAttendees());
            dateBeforeHolder[0] = m.getMeetingDate();
            if (patch.containsKey("title"))       m.setTitle((String) patch.get("title"));
            if (patch.containsKey("description")) m.setDescription((String) patch.get("description"));
            if (patch.containsKey("agenda"))      m.setAgenda((String) patch.get("agenda"));
            if (patch.containsKey("notes"))       m.setNotes((String) patch.get("notes"));
            if (patch.containsKey("summary"))     m.setSummary((String) patch.get("summary"));
            if (patch.containsKey("status"))      m.setStatus((String) patch.get("status"));
            if (patch.containsKey("projectId"))   m.setProjectId((String) patch.get("projectId"));
            if (patch.containsKey("durationMins") && patch.get("durationMins") instanceof Number)
                m.setDurationMins(((Number) patch.get("durationMins")).intValue());
            if (patch.containsKey("location"))    m.setLocation((String) patch.get("location"));
            if (patch.get("timezone") instanceof String z && cleanZone(z) != null) m.setTimezone(cleanZone(z));
            if (patch.containsKey("meetingDate") && patch.get("meetingDate") != null) {
                LocalDateTime when = parseUtc(String.valueOf(patch.get("meetingDate")));
                if (when == null)
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid meetingDate");
                m.setMeetingDate(when);
            }
            @SuppressWarnings("unchecked")
            List<String> attendees = (List<String>) patch.get("attendees");
            if (attendees != null) m.setAttendees(cleanAttendees(attendees));
            if (patch.containsKey("meetingType")) m.setMeetingType((String) patch.get("meetingType"));
            // Merge by projectId rather than replace wholesale — the modal only
            // edits structural fields (statusSnapshot/quickUpdate/discussionNotes);
            // overwriting the list would destroy actionItemIds/blockerIds/decisionIds
            // already attached via the project sub-resource endpoints.
            if (patch.get("projectDiscussions") instanceof List<?> rawList) {
                for (Object rawObj : rawList) {
                    if (!(rawObj instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> raw = (Map<String, Object>) rawObj;
                    String projectId = (String) raw.get("projectId");
                    if (projectId == null || projectId.isBlank()) continue;
                    Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
                    if (raw.get("statusSnapshot")   != null) pd.setStatusSnapshot((String) raw.get("statusSnapshot"));
                    if (raw.get("quickUpdate")      != null) pd.setQuickUpdate((String) raw.get("quickUpdate"));
                    if (raw.get("discussionNotes")  != null) pd.setDiscussionNotes((String) raw.get("discussionNotes"));
                    pd.setUpdatedAt(LocalDateTime.now());
                }
            }
            m.setUpdatedAt(LocalDateTime.now());
            return meetingRepository.save(m);
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        // Only people who were just added get an invitation, not everyone again each time the meeting is edited.
        meetingNotifier.invite(updated, com.prowosma.backend.service.MeetingNotifier.newlyAdded(attendeesBefore, updated.getAttendees()),
                auth == null ? null : auth.getName());
        if ("FOLLOWING".equalsIgnoreCase(scope) && updated.getSeriesId() != null) applyToFollowing(updated, patch, dateBeforeHolder[0], auth == null ? null : auth.getName());
        return updated;
    }

    /**
     * Sends the invitation e-mail again, for a meeting whose invitations were never sent (or got lost). Body (optional): {"emails": [...]} to
     * pick some of the attendees; without it, every attendee gets it. Only the person who made the meeting, or an admin, may do this, at most
     * once a minute per meeting. Answers who the mail server accepted and who it did not.
     */
    @PostMapping("/{id}/resend-invites")
    public Map<String, Object> resendInvites(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .filter(x -> java.util.Objects.equals(x.getWorkspaceId(), workspaceContext.getWorkspaceId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        if (auth == null || !ownershipService.canModify(auth.getName(), m.getCreatedBy()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the person who made this meeting, or an admin, can send its invitations again.");
        if ("CANCELLED".equals(m.getStatus()) || "COMPLETED".equals(m.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This meeting is " + m.getStatus().toLowerCase() + ", so there is nothing to invite people to.");
        if (m.getInvitesResentAt() != null && m.getInvitesResentAt().isAfter(LocalDateTime.now().minusMinutes(1)))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "The invitations were just sent again. Please wait a minute before trying again.");

        Set<String> everyone = new LinkedHashSet<>(com.prowosma.backend.service.MeetingNotifier.newlyAdded(List.of(), m.getAttendees()));
        everyone.remove(auth.getName() == null ? "" : auth.getName().trim().toLowerCase(Locale.ROOT));       // the organizer already knows
        Set<String> chosen = everyone;
        if (body != null && body.get("emails") instanceof List<?> picked && !picked.isEmpty()) {
            Set<String> wanted = com.prowosma.backend.service.MeetingNotifier.newlyAdded(List.of(),
                    picked.stream().map(String::valueOf).toList());
            chosen = new LinkedHashSet<>(everyone);
            chosen.retainAll(wanted);                                                                    // only people actually on this meeting
        }
        if (chosen.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is nobody to invite: add attendees to the meeting first.");
        if (chosen.size() > com.prowosma.backend.service.MeetingNotifier.RESEND_LIMIT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at most " + com.prowosma.backend.service.MeetingNotifier.RESEND_LIMIT + " people at a time.");

        Map<String, Boolean> outcome = meetingNotifier.resend(m, chosen, auth.getName());
        m.setInvitesResentAt(LocalDateTime.now());
        meetingRepository.save(m);
        List<String> sent = outcome.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        List<String> failed = outcome.entrySet().stream().filter(e -> !e.getValue()).map(Map.Entry::getKey).toList();
        return Map.of("sent", sent, "failed", failed);
    }

    /** Add a typed ActionItem */
    @PostMapping("/{id}/action-items")
    public Meeting addActionItem(@PathVariable String id,
                                  @RequestBody Map<String, String> body,
                                  Authentication auth) {
        return meetingRepository.findById(id).map(m -> {
            ActionItem item = new ActionItem();
            item.setId(UUID.randomUUID().toString());
            item.setTitle(body.getOrDefault("title", ""));
            item.setAssignee(body.getOrDefault("assignee", auth.getName()));
            item.setDueDate(body.get("dueDate"));
            item.setDone(false);
            item.setConverted(false);
            item.setCreatedAt(LocalDateTime.now());
            if (m.getActionItems() == null) m.setActionItems(new ArrayList<>());
            m.getActionItems().add(item);
            m.setUpdatedAt(LocalDateTime.now());
            return meetingRepository.save(m);
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
    }

    /** Toggle action item done/undone */
    @PatchMapping("/{id}/action-items/{itemId}/toggle")
    public Meeting toggleActionItem(@PathVariable String id, @PathVariable String itemId) {
        return meetingRepository.findById(id).map(m -> {
            if (m.getActionItems() != null) {
                m.getActionItems().stream()
                    .filter(a -> itemId.equals(a.getId()))
                    .findFirst()
                    .ifPresent(a -> a.setDone(!a.isDone()));
            }
            m.setUpdatedAt(LocalDateTime.now());
            return meetingRepository.save(m);
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
    }

    @PostMapping("/{id}/complete")
    public Meeting complete(@PathVariable String id) {
        return meetingRepository.findById(id).map(m -> {
            m.setStatus("COMPLETED");
            m.setUpdatedAt(LocalDateTime.now());
            return meetingRepository.save(m);
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
    }

    /** "This and the ones after it": the same changes go to the later meetings of the series, and a change of day or time moves them by the same amount. Notes, summaries and status stay per meeting. */
    private void applyToFollowing(Meeting edited, Map<String, Object> patch, LocalDateTime dateBefore, String actor) {
        for (Meeting m : meetingRepository.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceContext.getWorkspaceId(), edited.getSeriesId())) {
            if (m.getSeriesIndex() == null || edited.getSeriesIndex() == null || m.getSeriesIndex() <= edited.getSeriesIndex()) continue;
            List<String> before = m.getAttendees() == null ? List.of() : new ArrayList<>(m.getAttendees());
            if (patch.containsKey("title")) m.setTitle((String) patch.get("title"));
            if (patch.containsKey("description")) m.setDescription((String) patch.get("description"));
            if (patch.containsKey("agenda")) m.setAgenda((String) patch.get("agenda"));
            if (patch.containsKey("projectId")) m.setProjectId((String) patch.get("projectId"));
            if (patch.containsKey("location")) m.setLocation((String) patch.get("location"));
            if (patch.containsKey("meetingType")) m.setMeetingType((String) patch.get("meetingType"));
            if (patch.get("durationMins") instanceof Number n) m.setDurationMins(n.intValue());
            if (patch.get("attendees") instanceof List<?>) m.setAttendees(new ArrayList<>(edited.getAttendees()));
            if (patch.get("meetingDate") != null && dateBefore != null && edited.getMeetingDate() != null && m.getMeetingDate() != null)
                m.setMeetingDate(com.prowosma.backend.service.MeetingRecurrence.shift(m.getMeetingDate(), dateBefore, edited.getMeetingDate(), edited.getTimezone()));
            m.setUpdatedAt(LocalDateTime.now());
            Meeting saved = meetingRepository.save(m);
            meetingNotifier.invite(saved, com.prowosma.backend.service.MeetingNotifier.newlyAdded(before, saved.getAttendees()), actor);
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(@PathVariable String id, @RequestParam(required = false) String scope) {
        // The tenant guard already leaves another workspace's meeting untouched, but it answered "deleted" all the same. Say what happened:
        // a meeting that isn't in this workspace (or doesn't exist) is "not found", so the screen doesn't claim a delete that never was.
        Meeting m = meetingRepository.findById(id)
                .filter(x -> java.util.Objects.equals(x.getWorkspaceId(), workspaceContext.getWorkspaceId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        int removed = 1;
        if ("FOLLOWING".equalsIgnoreCase(scope) && m.getSeriesId() != null && m.getSeriesIndex() != null) {
            for (Meeting x : meetingRepository.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(m.getWorkspaceId(), m.getSeriesId()))
                if (x.getSeriesIndex() != null && x.getSeriesIndex() > m.getSeriesIndex()) { meetingRepository.delete(x); removed++; }
        }
        meetingRepository.delete(m);
        return ResponseEntity.ok(Map.of("message", removed > 1 ? removed + " meetings deleted" : "Meeting deleted"));
    }

    // ── Meeting Continuity ────────────────────────────────────────────

    /**
     * Pre-meeting "prepare" view — carry-forward context without needing
     * a meeting to exist yet. Also reused by the Dashboard's meeting-pulse
     * card.
     */
    @GetMapping("/prepare")
    public Map<String, Object> prepare(@RequestParam(required = false) List<String> projectIds) {
        return continuityService.getCarryForward(workspaceContext.getWorkspaceId(), projectIds);
    }

    /** Carry-forward context scoped to whatever projects this meeting has already selected. */
    @GetMapping("/{id}/continuity")
    public Map<String, Object> continuity(@PathVariable String id) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        List<String> projectIds = m.getProjectDiscussions().stream()
                .map(Meeting.ProjectDiscussion::getProjectId).distinct().toList();
        return continuityService.getCarryForward(m.getWorkspaceId(), projectIds);
    }

    /** "Since Last Meeting" — diffs against the linked previous meeting. */
    @GetMapping("/{id}/whats-changed")
    public Map<String, Object> whatsChanged(@PathVariable String id) {
        return continuityService.getWhatsChanged(id);
    }

    /** End-of-meeting summary, reviewable before the meeting is closed. */
    @GetMapping("/{id}/summary")
    public Map<String, Object> summary(@PathVariable String id) {
        return continuityService.getMeetingSummary(id);
    }

    /** Full history of meetings that discussed a given project. */
    @GetMapping("/project/{projectId}")
    public PagedResponse<Meeting> getByProject(@PathVariable String projectId,
                                                @RequestParam(defaultValue = "0")  int page,
                                                @RequestParam(defaultValue = "50") int size) {
        String wsId = workspaceContext.getWorkspaceId();
        return PagedResponse.ofList(
                meetingRepository.findByWorkspaceIdAndProjectDiscussions_ProjectIdOrderByMeetingDateDesc(wsId, projectId),
                page, Math.min(size, 200));
    }

    /**
     * Day-to-day trends derived from existing timestamps — meetings held,
     * actions created/completed, open-item burnup, blocker open/resolve
     * rate, decisions made, and at-risk project count, per day.
     */
    @GetMapping("/trends")
    public List<Map<String, Object>> trends(@RequestParam(defaultValue = "14") int days) {
        return continuityService.getTrends(workspaceContext.getWorkspaceId(), days);
    }

    // ── Project discussions (multi-project meeting content) ───────────

    private Meeting.ProjectDiscussion findOrCreateDiscussion(Meeting m, String projectId) {
        if (m.getProjectDiscussions() == null) m.setProjectDiscussions(new ArrayList<>());
        return m.getProjectDiscussions().stream()
                .filter(pd -> projectId.equals(pd.getProjectId()))
                .findFirst()
                .orElseGet(() -> {
                    Meeting.ProjectDiscussion pd = new Meeting.ProjectDiscussion();
                    pd.setProjectId(projectId);
                    m.getProjectDiscussions().add(pd);
                    return pd;
                });
    }

    /** Add or update the discussion block for a project in this meeting (upsert by projectId). */
    @PostMapping("/{id}/projects")
    public Meeting upsertProjectDiscussion(@PathVariable String id, @RequestBody Map<String, String> body) {
        return meetingRepository.findById(id).map(m -> {
            String projectId = body.get("projectId");
            if (projectId == null || projectId.isBlank())
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "projectId is required");
            Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
            if (body.containsKey("statusSnapshot")) pd.setStatusSnapshot(body.get("statusSnapshot"));
            if (body.containsKey("quickUpdate"))    pd.setQuickUpdate(body.get("quickUpdate"));
            if (body.containsKey("discussionNotes")) pd.setDiscussionNotes(body.get("discussionNotes"));
            pd.setUpdatedAt(LocalDateTime.now());
            m.setUpdatedAt(LocalDateTime.now());
            return meetingRepository.save(m);
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
    }

    /** Create a brand-new action item scoped to this meeting + project. */
    @PostMapping("/{id}/projects/{projectId}/action-items")
    public MeetingActionItem addActionItemForProject(@PathVariable String id, @PathVariable String projectId,
                                                       @RequestBody MeetingActionItem body, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        if (body.getProjectIds() == null || body.getProjectIds().isEmpty())
            body.setProjectIds(new ArrayList<>(List.of(projectId)));
        MeetingActionItem created = actionItemService.create(body, id, auth.getName());
        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        pd.getActionItemIds().add(created.getId());
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return created;
    }

    /** Carry an existing (previously raised) action item into this meeting's discussion. */
    @PostMapping("/{id}/projects/{projectId}/action-items/{actionItemId}/carry")
    public MeetingActionItem carryActionItem(@PathVariable String id, @PathVariable String projectId,
                                              @PathVariable String actionItemId) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        MeetingActionItem touched = actionItemService.touchInMeeting(actionItemId, id);
        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        if (!pd.getActionItemIds().contains(actionItemId)) pd.getActionItemIds().add(actionItemId);
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return touched;
    }

    /** Create a brand-new blocker/risk (RaidEntry) scoped to this meeting + project. */
    @PostMapping("/{id}/projects/{projectId}/blockers")
    public RaidEntry addBlockerForProject(@PathVariable String id, @PathVariable String projectId,
                                           @RequestBody RaidEntry body, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        body.setOrganizationId(workspaceContext.getWorkspaceId());
        body.setProjectId(projectId);
        if (body.getType() == null) body.setType("ISSUE");
        if (body.getStatus() == null) body.setStatus("OPEN");
        body.setCreatedBy(auth.getName());
        body.setCreatedAt(LocalDateTime.now());
        body.setUpdatedAt(LocalDateTime.now());
        RaidEntry saved = raidRepository.save(body);
        RaidEntry linked = continuityService.linkRaidToMeeting(saved.getId(), id, true, auth.getName());

        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        pd.getBlockerIds().add(linked.getId());
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return linked;
    }

    /** Carry an existing blocker/risk into this meeting's discussion. */
    @PostMapping("/{id}/projects/{projectId}/blockers/{raidId}/carry")
    public RaidEntry carryBlocker(@PathVariable String id, @PathVariable String projectId,
                                   @PathVariable String raidId, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        RaidEntry touched = continuityService.linkRaidToMeeting(raidId, id, false, auth.getName());
        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        if (!pd.getBlockerIds().contains(raidId)) pd.getBlockerIds().add(raidId);
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return touched;
    }

    /** Create a brand-new decision scoped to this meeting + project. */
    @PostMapping("/{id}/projects/{projectId}/decisions")
    public Decision addDecisionForProject(@PathVariable String id, @PathVariable String projectId,
                                           @RequestBody Decision body, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        body.setOrganizationId(workspaceContext.getWorkspaceId());
        if (body.getLinkedProjectIds() == null) body.setLinkedProjectIds(new ArrayList<>());
        if (!body.getLinkedProjectIds().contains(projectId)) body.getLinkedProjectIds().add(projectId);
        if (body.getStatus() == null) body.setStatus("OPEN");
        body.setCreatedBy(auth.getName());
        body.setCreatedAt(LocalDateTime.now());
        body.setUpdatedAt(LocalDateTime.now());
        Decision saved = decisionRepository.save(body);
        Decision linked = continuityService.linkDecisionToMeeting(saved.getId(), id, true, auth.getName());

        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        pd.getDecisionIds().add(linked.getId());
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return linked;
    }

    /** Reference an existing (already-decided or still-open) decision from this meeting. */
    @PostMapping("/{id}/projects/{projectId}/decisions/{decisionId}/carry")
    public Decision carryDecision(@PathVariable String id, @PathVariable String projectId,
                                   @PathVariable String decisionId, Authentication auth) {
        Meeting m = meetingRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Meeting not found: " + id));
        Decision touched = continuityService.linkDecisionToMeeting(decisionId, id, false, auth.getName());
        Meeting.ProjectDiscussion pd = findOrCreateDiscussion(m, projectId);
        if (!pd.getDecisionIds().contains(decisionId)) pd.getDecisionIds().add(decisionId);
        pd.setUpdatedAt(LocalDateTime.now());
        m.setUpdatedAt(LocalDateTime.now());
        meetingRepository.save(m);
        return touched;
    }

    /**
     * Meeting times are stored as UTC LocalDateTime. Accepts "...Z" or an
     * explicit offset (converted to UTC) as well as a plain local date-time
     * (taken as already UTC, matching how create() stores it). Null if
     * unparseable.
     */
    /** A time zone id we can use, or null: anything else (unknown, too long, not text) is ignored rather than stored. */
    static String cleanZone(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 64) return null;
        try { return java.time.ZoneId.of(raw.trim()).getId(); } catch (RuntimeException e) { return null; }
    }

    static LocalDateTime parseUtc(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try {
            return java.time.OffsetDateTime.parse(s)
                .withOffsetSameInstant(java.time.ZoneOffset.UTC)
                .toLocalDateTime();
        } catch (java.time.format.DateTimeParseException ignored) { }
        try {
            return LocalDateTime.parse(s);
        } catch (java.time.format.DateTimeParseException ignored) {
            return null;
        }
    }
}
