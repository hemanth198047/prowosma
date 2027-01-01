package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** MKT-010 / CRM-011: templates, sends, A/B test, tracking, limits, bounces and the journey e-mail step. The mail gateway is a fake: nothing is ever sent. */
class CrmEmailingTest extends ProwosmaTestBase {
    @Autowired CrmEmailing em;
    @Autowired CrmJourneys journeys;
    @Autowired CrmMarketingPlus marketing;
    @MockitoBean MailGateway mail;
    CrmContext.Ctx sys;
    static final String[] COLS = {"crm_leads", "crm_mkt_lists", "crm_journeys", "crm_journey_enrolments", "crm_activities", "crm_email_templates", "crm_email_sends", "crm_email_recipients", "crm_email_settings", "crm_email_soft", "crm_suppressions", "crm_mkt_secret", "crm_audit"};

    @BeforeEach void clean() {
        for (String c : COLS) mongoTemplate.dropCollection(c);
        reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        ReflectionTestUtils.setField(em, "publicApi", "");
        sys = new CrmContext.Ctx(workspaceId, ownerEmail, CrmRole.CRM_ADMIN);
        em.saveSettings(sys, Map.of("postalAddress", "Acme Ltd, 1 Main Road, Chennai"));
    }

    CrmLead lead(String id, String name, boolean consent) {
        CrmLead l = new CrmLead(); l.setId(id); l.setOrganizationId(workspaceId); l.setStatus("WORKING"); l.setDisplayName(name); l.setEmail(id + "@c.test"); l.setMarketingConsent(consent); l.setPhone("+9198" + Math.abs(id.hashCode() % 100000000));
        l.setOwnerEmail(ownerEmail); l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now()); return mongoTemplate.save(l);
    }
    String list(String... ids) {
        CrmMktList l = new CrmMktList(); l.setId("l-" + ids.length + ids[0]); l.setOrganizationId(workspaceId); l.setName("L" + ids.length + ids[0]); l.setKind("LEAD"); l.setMode("STATIC"); l.setMemberIds(List.of(ids)); mongoTemplate.save(l); return l.getId();
    }
    String tpl(String name, String subject, String url) {
        return em.saveTemplate(sys, null, Map.of("name", name, "subject", subject, "blocks", List.of(Map.of("type", "HEADING", "text", "Hello {{firstName}}"), Map.of("type", "TEXT", "text", "Offer for {{name}}"), Map.of("type", "BUTTON", "label", "Open", "url", url)))).getId();
    }
    CrmEmailSend draft(String listId, Object variants, Map<String, Object> extra) {
        Map<String, Object> b = new HashMap<>(Map.of("name", "Spring", "listId", listId, "variants", variants)); b.putAll(extra); return em.saveSend(sys, null, b);
    }
    static Map<String, Object> v(String templateId) { return Map.of("templateId", templateId); }

    @Test void templatesAreValidatedEscapedAndNeedAnAddress() {
        assertThatThrownBy(() -> em.saveTemplate(sys, null, Map.of("name", "x", "subject", "Hi {{nope}}", "blocks", List.of(Map.of("type", "TEXT", "text", "a"))))).hasMessageContaining("merge field");
        assertThatThrownBy(() -> em.saveTemplate(sys, null, Map.of("name", "x", "subject", "Hi", "blocks", List.of(Map.of("type", "BUTTON", "label", "Go", "url", "javascript:alert(1)"))))).hasMessageContaining("http");
        assertThatThrownBy(() -> em.saveTemplate(sys, null, Map.of("name", "x", "subject", "Hi", "blocks", List.of(Map.of("type", "SCRIPT"))))).hasMessageContaining("block type");
        assertThatThrownBy(() -> em.saveTemplate(sys, null, Map.of("name", "x", "subject", "Hi", "blocks", List.of()))).isInstanceOf(CrmException.class);
        String id = em.saveTemplate(sys, null, Map.of("name", "Evil", "subject", "Hi", "blocks", List.of(Map.of("type", "TEXT", "text", "<script>alert(1)</script> {{firstName}}")))).getId();
        String html = (String) em.preview(sys, id).get("html");
        assertThat(html).doesNotContain("<script>").contains("&lt;script&gt;").contains("Unsubscribe").contains("Acme Ltd");
        mongoTemplate.dropCollection("crm_email_settings");
        assertThatThrownBy(() -> em.testSend(sys, id)).hasMessageContaining("postal address");
        em.saveSettings(sys, Map.of("postalAddress", "Acme"));
        em.testSend(sys, id);
        verify(mail).send(eq(ownerEmail), any(), startsWith("[Test]"), anyString());   // only ever to the person who pressed it
    }

    @Test void onlyConsentingUnsuppressedPeopleAreMailed_theCountMustBeConfirmed_andConsentIsRecheckedAtSending() {
        lead("a", "Asha Rao", true); lead("b", "Ben Kar", true); lead("c", "Cy Lee", true); lead("d", "Di No", false); lead("e", "Eve Sup", true);
        marketing.suppressFrom(workspaceId, "e@c.test", "MANUAL", "test");
        String l = list("a", "b", "c", "d", "e"); String t = tpl("Spring", "Hi {{firstName}}", "https://shop.test/x");
        CrmEmailSend x = draft(l, List.of(v(t)), Map.of());
        Map<String, Object> aud = em.audience(sys, x.getId());
        assertThat(aud.get("canMail")).isEqualTo(3); assertThat(aud.get("leftOut")).isEqualTo(2);
        assertThatThrownBy(() -> em.start(sys, x.getId(), Map.of("confirmCount", 5))).hasMessageContaining("Confirm the number");
        assertThatThrownBy(() -> em.start(sys, x.getId(), Map.of())).hasMessageContaining("Confirm the number");
        verifyNoInteractions(mail);
        em.start(sys, x.getId(), Map.of("confirmCount", 3));
        assertThatThrownBy(() -> em.start(sys, x.getId(), Map.of("confirmCount", 3))).hasMessageContaining("already been started");
        // one of them withdraws consent after the send was queued
        CrmLead b = mongoTemplate.findById("b", CrmLead.class); b.setMarketingConsent(false); mongoTemplate.save(b);
        assertThat(em.tick(workspaceId, Instant.now())).isEqualTo(3);
        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class), subj = ArgumentCaptor.forClass(String.class), html = ArgumentCaptor.forClass(String.class);
        verify(mail, times(2)).send(to.capture(), any(), subj.capture(), html.capture());
        assertThat(to.getAllValues()).containsExactlyInAnyOrder("a@c.test", "c@c.test").doesNotContain("b@c.test", "d@c.test", "e@c.test");
        assertThat(subj.getAllValues()).contains("Hi Asha").contains("Hi Cy");
        assertThat(html.getAllValues().get(0)).contains("/unsubscribe/").contains("https://shop.test/x").doesNotContain("/api/public/crm/t/");
        CrmEmailSend done = em.send(sys, x.getId());
        assertThat(done.getStatus()).isEqualTo("DONE"); assertThat(done.getSent()).isEqualTo(2); assertThat(done.getSkipped()).isEqualTo(1);
        // the unsubscribe link in the mail really works for that address
        String tok = html.getAllValues().get(0).replaceAll("(?s).*/unsubscribe/([A-Za-z0-9_.-]+)\".*", "$1");
        marketing.unsubscribe(tok);
        assertThat(marketing.isSuppressed(workspaceId, to.getAllValues().get(0))).isTrue();
    }

    @Test void theDailyLimitStopsSendingAndAStreakOfRefusalsPausesTheSend() {
        for (String n : new String[]{"a", "b", "c", "d", "e"}) lead(n, n.toUpperCase() + " Person", true);
        String l = list("a", "b", "c", "d", "e"); String t = tpl("Spring", "Hi", "https://shop.test/x");
        em.saveSettings(sys, Map.of("dailyCap", 2));
        CrmEmailSend x = draft(l, List.of(v(t)), Map.of()); em.start(sys, x.getId(), Map.of("confirmCount", 5));
        assertThat(em.tick(workspaceId, Instant.now())).isEqualTo(2);
        assertThat(em.tick(workspaceId, Instant.now())).as("limit reached").isZero();
        assertThat(em.send(sys, x.getId()).getStatus()).isEqualTo("SENDING");
        em.saveSettings(sys, Map.of("dailyCap", 100));
        em.tick(workspaceId, Instant.now());
        assertThat(em.send(sys, x.getId()).getStatus()).isEqualTo("DONE");
        // refusals
        mongoTemplate.dropCollection("crm_email_recipients"); reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(false);
        CrmEmailSend y = draft(list("a", "b", "c", "d"), List.of(v(t)), Map.of("name", "Second")); em.start(sys, y.getId(), Map.of("confirmCount", 4));
        em.tick(workspaceId, Instant.now());
        CrmEmailSend py = em.send(sys, y.getId());
        assertThat(py.getStatus()).isEqualTo("PAUSED"); assertThat(py.getPausedReason()).contains("in a row"); assertThat(py.getFailed()).isEqualTo(3);
        verify(mail, times(3)).send(anyString(), any(), anyString(), anyString());
        em.cancel(sys, y.getId());
        assertThat(em.send(sys, y.getId()).getStatus()).isEqualTo("CANCELLED");
    }

    @Test void anABTestSendsVariantsToAGroupThenTheWinnerToTheRest() {
        ReflectionTestUtils.setField(em, "publicApi", "https://api.example.test");
        String[] ids = {"a", "b", "c", "d", "e", "f", "g", "h", "i", "j"};
        for (String n : ids) lead(n, n.toUpperCase() + " Person", true);
        String t1 = tpl("Plain", "Subject A", "https://shop.test/a"), t2 = tpl("Bold", "Subject B", "https://shop.test/b");
        CrmEmailSend x = draft(list(ids), List.of(v(t1), v(t2)), Map.of("testPercent", 50, "waitHours", 2, "metric", "CLICK"));
        assertThatThrownBy(() -> em.saveSend(sys, x.getId(), Map.of("testPercent", 80))).hasMessageContaining("10 to 50");
        em.start(sys, x.getId(), Map.of("confirmCount", 10));
        Instant t0 = Instant.now();
        assertThat(em.tick(workspaceId, t0)).isEqualTo(5);
        assertThat(em.send(sys, x.getId()).getStatus()).isEqualTo("TESTING");
        // a recipient of variant B clicks; nobody on A does
        CrmEmailRecipient clicker = mongoTemplate.find(Query.query(Criteria.where("sendId").is(x.getId()).and("variant").is("B").and("status").is("SENT")), CrmEmailRecipient.class).get(0);
        assertThat(em.clicked(clicker.getId(), 0)).isEqualTo("https://shop.test/b");
        assertThat(em.clicked(clicker.getId(), 1)).isNull();
        assertThat(em.clicked("nope", 0)).isNull();
        em.opened(clicker.getId());
        assertThat(em.tick(workspaceId, t0.plus(1, ChronoUnit.HOURS))).as("still waiting for the winner").isZero();
        assertThat(em.send(sys, x.getId()).getWinner()).isNull();
        reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        em.tick(workspaceId, t0.plus(3, ChronoUnit.HOURS));
        CrmEmailSend after = em.send(sys, x.getId());
        assertThat(after.getWinner()).isEqualTo("B");
        em.tick(workspaceId, t0.plus(3, ChronoUnit.HOURS));
        ArgumentCaptor<String> subj = ArgumentCaptor.forClass(String.class), html = ArgumentCaptor.forClass(String.class);
        verify(mail, times(5)).send(anyString(), any(), subj.capture(), html.capture());
        assertThat(subj.getAllValues()).containsOnly("Subject B");
        assertThat(html.getAllValues().get(0)).contains("https://api.example.test/api/public/crm/t/").contains("/o.gif").doesNotContain("https://shop.test/b\"");
        assertThat(em.send(sys, x.getId()).getStatus()).isEqualTo("DONE");
        Map<String, Object> res = em.results(sys, x.getId());
        assertThat(((List<?>) res.get("variants"))).hasSize(2);
        assertThat(((Map<?, ?>) ((List<?>) res.get("variants")).get(1)).get("clicked")).isEqualTo(1L);
    }

    @Test void trackingIsOffUntilTheServerHasAPublicAddress() {
        lead("a", "Asha Rao", true);
        CrmEmailSend x = draft(list("a"), List.of(v(tpl("T", "Hi", "https://shop.test/x"))), Map.of()); em.start(sys, x.getId(), Map.of("confirmCount", 1)); em.tick(workspaceId, Instant.now());
        assertThat(em.results(sys, x.getId()).get("note").toString()).contains("tracking is off");
    }

    @Test void bouncesSuppressOnlyAddressesWeMailedAndSoftOnesNeedThree() {
        lead("a", "Asha Rao", true); lead("b", "Ben Kar", true);
        CrmEmailSend x = draft(list("a", "b"), List.of(v(tpl("T", "Hi", "https://shop.test/x"))), Map.of()); em.start(sys, x.getId(), Map.of("confirmCount", 2)); em.tick(workspaceId, Instant.now());
        assertThatThrownBy(() -> em.recordBounce(workspaceId, "stranger@c.test", "HARD", "x", "t")).hasMessageContaining("doesn't exist");
        assertThat(em.recordBounce(workspaceId, "a@c.test", "HARD", "no such user", "t").get("suppressed")).isEqualTo(true);
        assertThat(marketing.isSuppressed(workspaceId, "a@c.test")).isTrue();
        assertThat(em.recordBounce(workspaceId, "b@c.test", "SOFT", "mailbox full", "t").get("suppressed")).isEqualTo(false);
        em.recordBounce(workspaceId, "b@c.test", "SOFT", "mailbox full", "t");
        assertThat(marketing.isSuppressed(workspaceId, "b@c.test")).isFalse();
        assertThat(em.recordBounce(workspaceId, "b@c.test", "SOFT", "mailbox full", "t").get("suppressed")).isEqualTo(true);
        assertThat(em.results(sys, x.getId())).isNotNull();
        assertThat(em.send(sys, x.getId()).getBounces()).isEqualTo(0);   // counted when results are read
        assertThat(((CrmEmailSend) em.results(sys, x.getId()).get("send")).getBounces()).isEqualTo(2);
    }

    @Test void aDeliveryFailureNoticeInTheSupportMailboxIsRecordedNotTurnedIntoATicket() {
        lead("a", "Asha Rao", true);
        CrmEmailSend x = draft(list("a"), List.of(v(tpl("T", "Hi", "https://shop.test/x"))), Map.of()); em.start(sys, x.getId(), Map.of("confirmCount", 1)); em.tick(workspaceId, Instant.now());
        Map<String, Object> dsn = Map.of("from", "MAILER-DAEMON@mx.test", "subject", "Undelivered Mail Returned to Sender", "text", "Reporting-MTA: dns; mx.test\nFinal-Recipient: rfc822; a@c.test\nAction: failed\nStatus: 5.1.1\n");
        Map<String, Object> r = em.handleIncomingBounce(workspaceId, dsn);
        assertThat(r.get("result")).isEqualTo("BOUNCE_RECORDED"); assertThat(r.get("kind")).isEqualTo("HARD"); assertThat(marketing.isSuppressed(workspaceId, "a@c.test")).isTrue();
        assertThat(em.handleIncomingBounce(workspaceId, Map.of("from", "asha@c.test", "subject", "Printer broken", "text", "help"))).as("ordinary mail").isNull();
        assertThat(em.handleIncomingBounce(workspaceId, Map.of("from", "mailer-daemon@mx.test", "subject", "Mail delivery failed", "text", "Final-Recipient: rfc822; never-mailed@c.test\nStatus: 5.1.1"))).as("an address we never mailed").isNull();
        assertThat(em.handleIncomingBounce(workspaceId, Map.of("from", "postmaster@mx.test", "subject", "Delayed", "text", "Final-Recipient: rfc822; a@c.test\nStatus: 4.2.2")).get("kind")).isEqualTo("SOFT");
    }

    @Test void aJourneyStepEmailsOnlyConsentingPeopleAndNotTwiceInADay() {
        lead("a", "Asha Rao", true); lead("b", "Ben Kar", false);
        String t = tpl("Welcome", "Welcome {{firstName}}", "https://shop.test/x"); String l = list("a", "b");
        Map<String, Object> step = Map.of("type", "SEND_TEMPLATE", "params", Map.of("templateId", t, "junk", "x"));
        String jid = (String) journeys.save(sys, null, Map.of("name", "Welcome", "listId", l, "steps", List.of(step, Map.of("type", "WAIT", "params", Map.of("days", "1")), step))).get("id");
        assertThatThrownBy(() -> journeys.save(sys, null, Map.of("name", "Bad", "listId", l, "steps", List.of(Map.of("type", "SEND_TEMPLATE", "params", Map.of())))) ).hasMessageContaining("template");
        mongoTemplate.dropCollection("crm_email_settings");
        assertThatThrownBy(() -> journeys.setStatus(sys, jid, "ACTIVE")).hasMessageContaining("postal address");
        em.saveSettings(sys, Map.of("postalAddress", "Acme Ltd"));
        journeys.setStatus(sys, jid, "ACTIVE");
        journeys.runDue(sys, Instant.now());
        verify(mail, times(1)).send(eq("a@c.test"), any(), eq("Welcome Asha"), anyString());
        verify(mail, never()).send(eq("b@c.test"), any(), anyString(), anyString());
        CrmJourneyEnrolment eb = mongoTemplate.findById(jid + ":b", CrmJourneyEnrolment.class);
        assertThat(String.join(" ", eb.getLog())).contains("may not be mailed");
        // the next day: the second e-mail step is blocked because a marketing e-mail already went to her within 24 hours
        journeys.runDue(sys, Instant.now().plus(25, ChronoUnit.HOURS));
        verify(mail, times(1)).send(eq("a@c.test"), any(), anyString(), anyString());
    }

    @Test void smsAndWhatsAppAreRecordedNotSent() {
        lead("a", "Asha Rao", true);
        CrmEmailSend x = em.saveSend(sys, null, Map.of("name", "Text", "channel", "SMS", "listId", list("a"), "variants", List.of(Map.of("body", "Hi {{firstName}}, sale today"))));
        em.start(sys, x.getId(), Map.of("confirmCount", 1));
        em.tick(workspaceId, Instant.now());
        verifyNoInteractions(mail);
        assertThat(em.recipients(sys, x.getId(), "RECORDED", 10)).hasSize(1);
        assertThat(em.send(sys, x.getId()).getStatus()).isEqualTo("DONE");
        assertThat(((List<?>) em.channelsView(sys).get("channels")).toString()).contains("SOCIAL").contains("Not connected");
        assertThatThrownBy(() -> em.saveSend(sys, null, Map.of("name", "T", "channel", "FAX", "listId", list("a"), "variants", List.of(Map.of("body", "x"))))).isInstanceOf(CrmException.class);
    }
}
