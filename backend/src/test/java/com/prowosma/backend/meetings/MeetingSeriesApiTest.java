package com.prowosma.backend.meetings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.model.Meeting;
import com.prowosma.backend.repository.MeetingRepository;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Repeating meetings in the Calendar (/api/meetings?repeat=), end to end: real HTTP stack, real filters, a real database.
 * Only the outgoing mail server is replaced, so every invitation that would leave the building can be counted.
 */
class MeetingSeriesApiTest extends TwoWorkspaceTestBase {

    static final String BASE = "/api/meetings";

    @Autowired ObjectMapper om;
    @Autowired MeetingRepository meetings;
    @MockitoBean EmailService email;

    @BeforeEach
    void clean() {
        meetings.deleteAll();
        when(email.sendHtmlEmailForWorkspace(any(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String json, int expected) throws Exception {
        b.header("Authorization", authHeader(token));
        if (ws != null) b.header("X-Workspace-Id", ws);
        if (json != null) b.contentType(MediaType.APPLICATION_JSON).content(json);
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as("%s %s -> %s", b.buildRequest(new org.springframework.mock.web.MockServletContext()).getMethod(),
                b.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI(), r.getResponse().getContentAsString()).isEqualTo(expected);
        return r;
    }

    JsonNode json(MvcResult r) throws Exception { return om.readTree(r.getResponse().getContentAsString()); }

    /** A meeting body whose start is {@code hoursFromNow} away, as the browser sends it (UTC, no offset). */
    String body(String title, int hoursFromNow, String... attendees) throws Exception {
        var m = om.createObjectNode();
        m.put("title", title);
        m.put("meetingDate", LocalDateTime.now().plusHours(hoursFromNow).withNano(0).toString());
        m.put("durationMins", 45);
        m.put("location", "https://meet.example.com/abc");
        var a = m.putArray("attendees");
        for (String x : attendees) a.add(x);
        return om.writeValueAsString(m);
    }

    JsonNode create(String token, String ws, String body) throws Exception { return json(call(post(BASE), token, ws, body, 200)); }

    Set<String> invitedAddresses(int expectedCalls) {
        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class);
        verify(email, timeout(5000).times(expectedCalls)).sendHtmlEmailForWorkspace(any(), to.capture(), any(), anyString(), anyString());
        return to.getAllValues().stream().map(String::toLowerCase).collect(Collectors.toSet());
    }

    String first(String title) throws Exception { return body(title, 48, "guest@corp.test"); }

    @Test void aWeeklySeriesMakesOneMeetingPerOccurrenceInvitesEachAndLinksThem() throws Exception {
        JsonNode head = json(call(post(BASE + "?repeat=WEEKLY&count=4"), memberToken(), workspaceId, first("Standup"), 200));
        assertThat(head.get("seriesIndex").asInt()).isEqualTo(1); assertThat(head.get("seriesCount").asInt()).isEqualTo(4);
        List<Meeting> all = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, head.get("seriesId").asText());
        assertThat(all).hasSize(4);
        for (int i = 1; i < 4; i++) assertThat(java.time.Duration.between(all.get(i - 1).getMeetingDate(), all.get(i).getMeetingDate()).toDays()).isEqualTo(7);
        assertThat(all).allSatisfy(m -> { assertThat(m.getTitle()).isEqualTo("Standup"); assertThat(m.getStatus()).isEqualTo("SCHEDULED"); assertThat(m.getWorkspaceId()).isEqualTo(workspaceId); assertThat(m.getAttendees()).containsExactly("guest@corp.test"); });
        invitedAddresses(4);
        assertThat(meetings.findByWorkspaceId(otherWorkspaceId, org.springframework.data.domain.Pageable.unpaged()).getContent()).isEmpty();
    }

    @Test void badRepeatRequestsAreRefusedAndNothingIsSaved() throws Exception {
        call(post(BASE + "?repeat=YEARLY&count=3"), memberToken(), workspaceId, first("x"), 400);
        call(post(BASE + "?repeat=WEEKLY&count=1"), memberToken(), workspaceId, first("x"), 400);
        call(post(BASE + "?repeat=WEEKLY&count=27"), memberToken(), workspaceId, first("x"), 400);
        call(post(BASE + "?repeat=WEEKLY&count=3"), memberToken(), workspaceId, "{\"title\":\"no date\"}", 400);
        assertThat(meetings.count()).isZero();
    }

    @Test void editingThisAndFollowingChangesLaterMeetingsAndMovesThemButNeverTheEarlierOnes() throws Exception {
        JsonNode head = json(call(post(BASE + "?repeat=WEEKLY&count=4"), memberToken(), workspaceId, first("Standup"), 200));
        String sid = head.get("seriesId").asText();
        List<Meeting> all = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid);
        Meeting second = all.get(1);
        String moved = second.getMeetingDate().plusDays(1).plusHours(1).toString();
        call(put(BASE + "/" + second.getId() + "?scope=FOLLOWING"), memberToken(), workspaceId, "{\"title\":\"Planning\",\"meetingDate\":\"" + moved + "\"}", 200);
        List<Meeting> after = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid);
        assertThat(after.get(0).getTitle()).isEqualTo("Standup"); assertThat(after.get(0).getMeetingDate()).isEqualTo(all.get(0).getMeetingDate());
        for (int i = 1; i < 4; i++) { assertThat(after.get(i).getTitle()).isEqualTo("Planning"); assertThat(after.get(i).getMeetingDate()).isEqualTo(all.get(i).getMeetingDate().plusDays(1).plusHours(1)); }
        // editing only one meeting leaves the rest alone
        call(put(BASE + "/" + after.get(3).getId()), memberToken(), workspaceId, "{\"title\":\"Solo\"}", 200);
        assertThat(meetings.findById(after.get(2).getId()).get().getTitle()).isEqualTo("Planning");
    }

    @Test void deletingThisAndFollowingKeepsTheEarlierOnes() throws Exception {
        JsonNode head = json(call(post(BASE + "?repeat=DAILY&count=5"), memberToken(), workspaceId, first("Check-in"), 200));
        String sid = head.get("seriesId").asText();
        Meeting third = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid).get(2);
        call(delete(BASE + "/" + third.getId() + "?scope=FOLLOWING"), memberToken(), workspaceId, null, 200);
        assertThat(meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid)).hasSize(2);
        call(delete(BASE + "/" + head.get("id").asText()), otherOwnerToken(), otherWorkspaceId, null, 404);
        assertThat(meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid)).hasSize(2);
    }

    @Test void anEndDateMakesTheSeriesRunUpToThatDay() throws Exception {
        String until = LocalDateTime.now().plusDays(2 + 20).toLocalDate().toString();     // first meeting in 2 days, weekly: 3 meetings fit up to day 22
        JsonNode head = json(call(post(BASE + "?repeat=WEEKLY&until=" + until), memberToken(), workspaceId, first("Weekly"), 200));
        List<Meeting> all = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, head.get("seriesId").asText());
        assertThat(all.size()).isBetween(3, 4);
        assertThat(all.get(all.size() - 1).getMeetingDate().toLocalDate()).isBeforeOrEqualTo(java.time.LocalDate.parse(until).plusDays(1));
        call(post(BASE + "?repeat=WEEKLY&until=" + LocalDateTime.now().plusDays(5).toLocalDate()), memberToken(), workspaceId, first("Too short"), 400);   // only one fits
        call(post(BASE + "?repeat=DAILY&until=" + LocalDateTime.now().plusDays(400).toLocalDate()), memberToken(), workspaceId, first("Too long"), 400);   // more than 104
        call(post(BASE + "?repeat=WEEKLY&until=banana"), memberToken(), workspaceId, first("Bad date"), 400);
    }

    @Test void aMeetingMadeEarlierCanBeTurnedIntoASeries_onlyByItsOwnerAndOnlyOnce() throws Exception {
        JsonNode one = create(memberToken(), workspaceId, first("Old one-off"));
        assertThat(one.has("seriesId") && !one.get("seriesId").isNull()).isFalse();
        call(post(BASE + "/" + one.get("id").asText() + "/repeat?repeat=WEEKLY&count=3"), otherOwnerToken(), otherWorkspaceId, null, 404);
        JsonNode head = json(call(post(BASE + "/" + one.get("id").asText() + "/repeat?repeat=WEEKLY&count=3"), memberToken(), workspaceId, null, 200));
        assertThat(head.get("id").asText()).isEqualTo(one.get("id").asText());
        assertThat(meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, head.get("seriesId").asText())).hasSize(3);
        call(post(BASE + "/" + one.get("id").asText() + "/repeat?repeat=WEEKLY&count=3"), memberToken(), workspaceId, null, 409);
    }

    @Test void aSeriesCanBeCarriedOnWithMoreMeetings_uptoTheLimit() throws Exception {
        JsonNode head = json(call(post(BASE + "?repeat=WEEKLY&count=3"), memberToken(), workspaceId, first("Standup"), 200));
        String sid = head.get("seriesId").asText();
        Meeting last = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid).get(2);
        call(post(BASE + "/" + last.getId() + "/extend?count=2"), otherOwnerToken(), otherWorkspaceId, null, 404);
        call(post(BASE + "/" + last.getId() + "/extend?count=2"), memberToken(), workspaceId, null, 200);
        List<Meeting> all = meetings.findByWorkspaceIdAndSeriesIdOrderBySeriesIndexAsc(workspaceId, sid);
        assertThat(all).hasSize(5);
        assertThat(all).allSatisfy(m -> assertThat(m.getSeriesCount()).isEqualTo(5));
        assertThat(java.time.Duration.between(all.get(2).getMeetingDate(), all.get(3).getMeetingDate()).toDays()).isEqualTo(7);
        call(post(BASE + "/" + last.getId() + "/extend?count=100"), memberToken(), workspaceId, null, 400);
    }
}
