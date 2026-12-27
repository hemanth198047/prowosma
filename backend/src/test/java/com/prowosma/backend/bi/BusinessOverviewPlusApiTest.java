package com.prowosma.backend.bi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.prowosma.backend.service.EmailService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** BI-010: dashboards, PDF, trend and unusual-value checks, e-mailed overview and breach alerts. E-mail is mocked: nothing real is sent. */
class BusinessOverviewPlusApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @Autowired BiJobs jobs;
    @Autowired com.prowosma.backend.repository.WorkspaceConfigRepository configs;
    @Autowired com.prowosma.backend.repository.AccessProfileRepository profiles;
    @MockitoBean EmailService email;
    static final String B = "/api/bi";

    @BeforeEach void clean() {
        reset(email); when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
        for (String c : new String[]{"bi_snapshots", "bi_thresholds", "bi_dashboards", "bi_subscriptions", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_departments", "hr_designations", "hr_member_roles"}) mongoTemplate.remove(new Query(), c);
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    void hire(String first) throws Exception {
        owner(post("/api/hr/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + first.toLowerCase() + "@t.test\",\"joinDate\":\"2020-01-05\"}", 201);
    }
    JsonNode metric(JsonNode overview, String key) {
        for (JsonNode m : overview) if (key.equals(m.get("key").asText())) return m;
        return null;
    }


    @Test void dashboardsHoldMetricsInOrderWithTheirViewAndOnlyTheMakerChangesThem() throws Exception {
        hire("Aa"); hire("Bb");
        owner(get(B + "/overview"), null, 200);
        String ok = "{\"name\":\"Monday\",\"shared\":true,\"widgets\":[{\"metric\":\"hr.headcount\",\"view\":\"trend\",\"title\":\"People\"},{\"metric\":\"hr.headcount\",\"view\":\"GAUGE\"}]}";
        String id = owner(post(B + "/dashboards"), ok, 201).get("id").asText();
        assertThat(raw(call(post(B + "/dashboards"), ownerToken(), workspaceId, "{\"name\":\"X\",\"widgets\":[{\"metric\":\"no.such\"}]}"))).contains("UNKNOWN_METRIC");
        assertThat(raw(call(post(B + "/dashboards"), ownerToken(), workspaceId, "{\"name\":\"X\",\"widgets\":[{\"metric\":\"hr.headcount\",\"view\":\"PIE\"}]}"))).contains("INVALID_VIEW");
        assertThat(raw(call(post(B + "/dashboards"), ownerToken(), workspaceId, "{\"name\":\" \",\"widgets\":[]}"))).contains("INVALID_NAME");
        JsonNode run = owner(get(B + "/dashboards/" + id + "/run"), null, 200);
        assertThat(run.get("widgets")).hasSize(2);
        JsonNode w0 = run.get("widgets").get(0);
        assertThat(w0.get("title").asText()).isEqualTo("People"); assertThat(w0.get("view").asText()).isEqualTo("TREND"); assertThat(w0.get("value").decimalValue()).isEqualByComparingTo("2"); assertThat(w0.get("history")).isNotEmpty();
        assertThat(run.get("widgets").get(1).get("title").asText()).isEqualTo("Headcount");
        assertThat(st(call(put(B + "/dashboards/" + id), memberToken(), workspaceId, ok))).as("not the maker").isIn(403, 404);
        assertThat(st(call(delete(B + "/dashboards/" + id), memberToken(), workspaceId, null))).isIn(403, 404);
        assertThat(st(call(get(B + "/dashboards/" + id + "/run"), otherOwnerToken(), otherWorkspaceId, null))).as("another workspace").isEqualTo(404);
        owner(put(B + "/dashboards/" + id), ok.replace("\"shared\":true", "\"shared\":false"), 200);
        assertThat(st(call(get(B + "/dashboards/" + id + "/run"), memberToken(), workspaceId, null))).as("private now").isIn(403, 404);
        assertThat(st(call(delete(B + "/dashboards/" + id), ownerToken(), workspaceId, null))).isEqualTo(204);
        assertThat(owner(get(B + "/dashboards"), null, 200)).isEmpty();
    }

    @Test void trendAndUnusualValueAreWorkedOutFromRecordedDaysAndSayWhenThereAreTooFew() throws Exception {
        hire("Aa");
        owner(get(B + "/overview"), null, 200);
        JsonNode few = owner(get(B + "/analysis?metric=hr.headcount"), null, 200);
        assertThat(few.get("trendNote").asText()).contains("at least 7"); assertThat(few.has("direction")).isFalse(); assertThat(few.has("unusual")).isFalse();
        // eleven earlier days of 10,11,12... then today's recorded value is far out
        mongoTemplate.remove(new Query(), "bi_snapshots");
        String org = workspaceId;
        for (int i = 11; i >= 1; i--) { BiSnapshot s = new BiSnapshot(); s.setId(org + ":hr.headcount:" + LocalDate.now().minusDays(i)); s.setOrganizationId(org); s.setMetric("hr.headcount"); s.setDay(LocalDate.now().minusDays(i).toString()); s.setValue(BigDecimal.valueOf(20 - i)); mongoTemplate.save(s); }
        JsonNode a = owner(get(B + "/analysis?metric=hr.headcount"), null, 200);   // today's value (1) is recorded by the overview call below the history call
        assertThat(a.get("days").asInt()).isGreaterThanOrEqualTo(11);
        assertThat(a.get("direction").asText()).isEqualTo("UP");
        assertThat(a.get("slopePerRecordedDay").decimalValue()).isPositive();
        assertThat(st(call(get(B + "/analysis?metric=no.such"), ownerToken(), workspaceId, null))).isEqualTo(404);
        owner(get(B + "/overview"), null, 200);        // records today's value (1)
        JsonNode today = owner(get(B + "/analysis?metric=hr.headcount"), null, 200);
        assertThat(today.get("unusual").asBoolean()).as("1 after nine-ish steady rises is far from the average").isTrue();
    }

    @Test void statisticsAreExactOnKnownNumbers() {
        java.util.List<BigDecimal> flat = java.util.Collections.nCopies(12, BigDecimal.TEN);
        assertThat(BiTrend.analyse(flat, 30).get("direction")).isEqualTo("FLAT");
        assertThat(BiTrend.analyse(flat, 30).get("unusual")).isEqualTo(false);
        java.util.List<BigDecimal> up = new java.util.ArrayList<>(); for (int i = 0; i < 10; i++) up.add(BigDecimal.valueOf(2L * i + 5));
        java.util.Map<String, Object> r = BiTrend.analyse(up, 5);
        assertThat((BigDecimal) r.get("slopePerRecordedDay")).isEqualByComparingTo("2");
        assertThat(((java.util.Map<?, ?>) r.get("projectedAfter")).get("value")).isEqualTo(new BigDecimal("33.00"));   // 5 + 2 x (9 + 5)
        java.util.List<BigDecimal> jump = new java.util.ArrayList<>(java.util.Collections.nCopies(10, BigDecimal.valueOf(100))); jump.add(BigDecimal.valueOf(100)); jump.add(BigDecimal.valueOf(500));
        assertThat(BiTrend.analyse(jump, 0).get("unusual")).as("a steady series that suddenly moves").isEqualTo(true);
    }

    @Test void theOverviewAsPdf() throws Exception {
        hire("Aa");
        MvcResult r = call(get(B + "/overview.pdf"), ownerToken(), workspaceId, null);
        assertThat(st(r)).isEqualTo(200); assertThat(r.getResponse().getContentType()).contains("application/pdf");
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(r.getResponse().getContentAsByteArray())) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
            assertThat(text).contains("Business overview").contains("Headcount").contains("People employed at the end of the current month");
        }
    }

    @Test void aBreachIsE_mailedOncePerStretchToTheOneWhoSetTheLimitAndHistoryIsRecordedWithoutAVisit() throws Exception {
        hire("Aa"); hire("Bb"); hire("Cc");
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":2}", 200);
        assertThat(jobs.run(Instant.now())[0]).isEqualTo(1);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), contains("Headcount"), contains("Headcount"));
        assertThat(mongoTemplate.count(new Query(), BiSnapshot.class)).as("history recorded by the job").isGreaterThan(0);
        assertThat(jobs.run(Instant.now())[0]).as("still breached: no second mail").isZero();
        assertThat(mongoTemplate.findAll(BiThreshold.class).get(0).getBreachedSince()).as("marked").isNotNull();
        mongoTemplate.remove(new Query().limit(1), "hr_employees");          // headcount falls to 2, so the limit is no longer passed; the limit itself is untouched
        jobs.run(Instant.now());
        assertThat(mongoTemplate.findAll(BiThreshold.class).get(0).getBreachedSince()).as("cleared by the job when it stops").isNull();
        hire("Dd");
        assertThat(jobs.run(Instant.now())[0]).as("a new stretch of breach").isEqualTo(1);
        verify(email, times(2)).sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString());
    }

    @Test void aFailedAlertIsRetriedTheNextMorning() throws Exception {
        hire("Aa"); hire("Bb");
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":1}", 200);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(false);
        assertThat(jobs.run(Instant.now())[0]).isZero();
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
        assertThat(jobs.run(Instant.now())[0]).isEqualTo(1);
    }

    @Test void anAlertWhoseEmailThrowsIsNotLost() throws Exception {
        hire("Aa"); hire("Bb");
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":1}", 200);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenThrow(new RuntimeException("smtp down"));
        assertThat(jobs.run(Instant.now())[0]).isZero();
        assertThat(mongoTemplate.findAll(BiThreshold.class).get(0).getBreachedSince()).as("not marked as told").isNull();
        org.mockito.Mockito.reset(email);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
        assertThat(jobs.run(Instant.now())[0]).isEqualTo(1);
    }

    @Test void theMailAndPdfShowValuesAsTheScreenDoes() {
        assertThat(BusinessOverview.display("money", new BigDecimal("12500.0000"))).isEqualTo("12,500.00");
        assertThat(BusinessOverview.display("count", new BigDecimal("3.0000"))).isEqualTo("3");
        assertThat(BusinessOverview.display("percent", new BigDecimal("12.50"))).isEqualTo("12.5%");
        assertThat(BusinessOverview.display("bytes", BigDecimal.valueOf(5L * 1048576))).isEqualTo("5.0 MB");
        assertThat(BusinessOverview.display("count", new BigDecimal("1E+3"))).as("no exponent").isEqualTo("1000");
    }

    @Test void aPersonUnderARestrictingAccessProfileGetsNoE_mailFromTheJob() throws Exception {
        hire("Aa"); hire("Bb");
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":1}", 200);
        owner(put(B + "/subscription"), "{\"frequency\":\"DAILY\"}", 200);
        com.prowosma.backend.model.AccessProfile p = new com.prowosma.backend.model.AccessProfile(); p.setOrganizationId(workspaceId); p.setName("Narrow"); p.setScope("ASSIGNED"); p = profiles.save(p);
        com.prowosma.backend.model.WorkspaceConfig cfg = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { com.prowosma.backend.model.WorkspaceConfig c = new com.prowosma.backend.model.WorkspaceConfig(); c.setWorkspaceId(workspaceId); return c; });
        cfg.setAccessControlEnabled(true); configs.save(cfg);
        // the owner is never restricted, so make the limit and the subscription belong to a member under a profile
        mongoTemplate.updateMulti(new Query(), new org.springframework.data.mongodb.core.query.Update().set("setBy", "member-under-profile@test.com"), BiThreshold.class);
        mongoTemplate.updateMulti(new Query(), new org.springframework.data.mongodb.core.query.Update().set("email", "member-under-profile@test.com"), BiSubscription.class);
        com.prowosma.backend.model.TeamMember t = new com.prowosma.backend.model.TeamMember(); t.setName("N"); t.setEmail("member-under-profile@test.com"); t.setRole("ADMIN"); t.setOrganizationId(workspaceId); t.setAccessProfileId(p.getId()); teamMemberRepository.save(t);
        try {
            int[] r = jobs.run(Instant.now());
            assertThat(r[0]).isZero(); assertThat(r[1]).isZero();
            verify(email, never()).sendHtmlEmailForWorkspace(anyString(), eq("member-under-profile@test.com"), any(), anyString(), anyString());
        } finally { cfg.setAccessControlEnabled(false); configs.save(cfg); }
    }

    @Test void aSubscriberGetsTheirOwnOverviewOnScheduleAndNobodyElseDoes() throws Exception {
        hire("Aa");
        assertThat(raw(call(put(B + "/subscription"), ownerToken(), workspaceId, "{\"frequency\":\"HOURLY\"}"))).contains("INVALID_FREQUENCY");
        assertThat(owner(put(B + "/subscription"), "{\"frequency\":\"weekly\"}", 200).get("frequency").asText()).isEqualTo("WEEKLY");
        assertThat(jobs.run(Instant.now())[1]).isEqualTo(1);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), eq("Your business overview"), contains("Headcount"));
        assertThat(jobs.run(Instant.now().plusSeconds(3600))[1]).as("not due again").isZero();
        assertThat(jobs.run(Instant.now().plus(java.time.Duration.ofDays(8)))[1]).isEqualTo(1);
        verify(email, never()).sendHtmlEmailForWorkspace(anyString(), eq(memberEmail), any(), anyString(), anyString());
        assertThat(st(call(delete(B + "/subscription"), ownerToken(), workspaceId, null))).isEqualTo(204);
        assertThat(owner(get(B + "/subscription"), null, 200).get("frequency").isNull()).isTrue();
        assertThat(jobs.run(Instant.now().plus(java.time.Duration.ofDays(30)))[1]).isZero();
    }
}
