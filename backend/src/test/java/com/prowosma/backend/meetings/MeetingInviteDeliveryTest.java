package com.prowosma.backend.meetings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.repository.MeetingRepository;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.service.MeetingNotifier;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Who actually gets a meeting invitation: attendees typed in any common way, the workspace's own mail settings, and a record of failures. */
class MeetingInviteDeliveryTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @Autowired MeetingRepository meetings;
    @MockitoBean EmailService email;

    @BeforeEach void clean() {
        meetings.deleteAll();
        when(email.sendHtmlEmailForWorkspace(any(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    MvcResult create(String... attendees) throws Exception {
        var m = om.createObjectNode(); m.put("title", "Planning"); m.put("meetingDate", LocalDateTime.now().plusHours(5).withNano(0).toString());
        var arr = m.putArray("attendees"); for (String a : attendees) arr.add(a);
        return mvc.perform(post("/api/meetings").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)
            .contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(m))).andReturn();
    }

    @Test void parsesEveryCommonWayOfTypingAttendees() {
        var p = MeetingNotifier.parseAddresses(List.of("a@x.com; b@y.com", "Carol <c@z.com>", "d@w.com\ne@v.com", "A@X.COM", "Bob"));
        assertThat(p.addresses()).containsExactly("a@x.com", "b@y.com", "c@z.com", "d@w.com", "e@v.com");
        assertThat(p.rejected()).containsExactly("Bob");
    }

    @Test void everyTypedAddressIsInvitedThroughTheWorkspacesOwnMailSettings() throws Exception {
        MvcResult r = create("a@x.com; b@y.com", "Carol <c@z.com>", "owner@test.com");
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(om.readTree(r.getResponse().getContentAsString()).get("attendees")).extracting(JsonNode::asText).containsExactly("a@x.com", "b@y.com", "c@z.com", "owner@test.com");
        ArgumentCaptor<String> ws = ArgumentCaptor.forClass(String.class), to = ArgumentCaptor.forClass(String.class);
        verify(email, timeout(5000).times(3)).sendHtmlEmailForWorkspace(ws.capture(), to.capture(), any(), anyString(), anyString());
        assertThat(to.getAllValues()).containsExactlyInAnyOrder("a@x.com", "b@y.com", "c@z.com");     // not the organizer
        assertThat(ws.getAllValues()).containsOnly(workspaceId);                                       // a background thread used to lose this and fall back to the server sender
    }

    @Test void anEntryWithNoAddressIsRefusedInsteadOfBeingKeptAndNeverMailed() throws Exception {
        MvcResult r = create("a@x.com", "Bob from finance");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(meetings.count()).isZero();
        verify(email, after(300).never()).sendHtmlEmailForWorkspace(any(), anyString(), any(), anyString(), anyString());
    }

    @Test void aRejectedInvitationIsRecordedOnTheMeeting() throws Exception {
        when(email.sendHtmlEmailForWorkspace(any(), eq("bad@x.com"), any(), anyString(), anyString())).thenReturn(false);
        String id = om.readTree(create("good@x.com", "bad@x.com").getResponse().getContentAsString()).get("id").asText();
        verify(email, timeout(5000).times(2)).sendHtmlEmailForWorkspace(any(), anyString(), any(), anyString(), anyString());
        long end = System.currentTimeMillis() + 5000; List<org.bson.Document> res = List.of();
        while (System.currentTimeMillis() < end) { res = meetings.findById(id).orElseThrow().getInviteResults(); if (res.size() == 2) break; Thread.sleep(100); }
        assertThat(res).hasSize(2);
        assertThat(res.stream().filter(d -> "bad@x.com".equals(d.getString("address"))).findFirst().orElseThrow().getBoolean("ok")).isFalse();
        assertThat(res.stream().filter(d -> "good@x.com".equals(d.getString("address"))).findFirst().orElseThrow().getBoolean("ok")).isTrue();
    }
}
