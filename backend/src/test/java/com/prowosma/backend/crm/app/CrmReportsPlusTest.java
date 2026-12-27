package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.CrmDashboard;
import com.prowosma.backend.crm.model.CrmSavedReport;
import com.prowosma.backend.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** CRM-020: reports sent to other workspace members (each run with their own access), PDF export, and dashboards of saved reports. E-mail is mocked. */
class CrmReportsPlusTest extends ProwosmaTestBase {
    @Autowired CrmSavedReports reports;
    @Autowired CrmDashboards dashboards;
    @MockitoBean EmailService email;
    CrmContext.Ctx admin, other, reader;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_saved_reports", "crm_dashboards"}) mongoTemplate.dropCollection(c);
        teamMemberRepository.deleteAll(teamMemberRepository.findAllByEmailAndOrganizationId("second@test.com", workspaceId));
        {
            com.prowosma.backend.model.TeamMember t = new com.prowosma.backend.model.TeamMember(); t.setName("Second"); t.setEmail("second@test.com"); t.setRole("MEMBER"); t.setOrganizationId(workspaceId); teamMemberRepository.save(t);
        }
        admin = new CrmContext.Ctx(workspaceId, ownerEmail, CrmRole.CRM_ADMIN);
        other = new CrmContext.Ctx(workspaceId, "second@test.com", CrmRole.SALES_MANAGER);
        reader = new CrmContext.Ctx(workspaceId, "ro@a.com", CrmRole.READ_ONLY);
        reset(email);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    private CrmSavedReport saved(CrmContext.Ctx who, Map<String, Object> extra) {
        Map<String, Object> b = new java.util.LinkedHashMap<>(Map.of("name", "Open tickets", "section", "pipeline"));
        b.putAll(extra);
        return reports.create(who, b);
    }

    @Test void aScheduledReportCanGoToOtherMembersWhoMustBeInTheWorkspace() {
        CrmSavedReport r = saved(admin, Map.of("schedule", "DAILY", "recipients", List.of("Second@Test.com", "second@test.com", ownerEmail)));
        assertThat(r.getRecipients()).as("lower-cased, no duplicates, not the owner").containsExactly("second@test.com");
        assertThatThrownBy(() -> saved(admin, Map.of("schedule", "DAILY", "recipients", List.of("stranger@elsewhere.test")))).isInstanceOf(CrmException.class).hasMessageContaining("isn't a member");
        assertThatThrownBy(() -> saved(admin, Map.of("recipients", List.of("second@test.com")))).as("needs a schedule").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> saved(admin, Map.of("schedule", "DAILY", "recipients", List.of("a1@test.com", "a2@test.com", "a3@test.com", "a4@test.com", "a5@test.com", "a6@test.com", "a7@test.com", "a8@test.com", "a9@test.com", "a10@test.com", "a11@test.com")))).isInstanceOf(CrmException.class);
        assertThat(reports.deliverDue(Instant.now())).isEqualTo(1);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), eq("Report: Open tickets"), anyString());
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq("second@test.com"), isNull(), eq("Report: Open tickets"), anyString());
        verifyNoMoreInteractions(email);
    }

    @Test void aRecipientWhoMayNotReadTheReportsDataGetsNothing() {
        saved(admin, Map.of("section", "tickets", "schedule", "DAILY", "recipients", List.of("second@test.com")));
        reports.deliverDue(Instant.now());
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), anyString(), anyString());
        verify(email, never()).sendHtmlEmailForWorkspace(anyString(), eq("second@test.com"), any(), anyString(), anyString());
    }

    @Test void aRecipientWhoHasLeftTheWorkspaceGetsNothing() {
        saved(admin, Map.of("schedule", "DAILY", "recipients", List.of("second@test.com")));
        teamMemberRepository.deleteAll(teamMemberRepository.findAllByEmailAndOrganizationId("second@test.com", workspaceId));
        assertThat(reports.deliverDue(Instant.now())).isEqualTo(1);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), anyString(), anyString());
        verify(email, never()).sendHtmlEmailForWorkspace(anyString(), eq("second@test.com"), any(), anyString(), anyString());
    }

    @Test void aReportCanBeExportedAsAPdfByWhoeverMayExportIt() {
        CrmSavedReport r = saved(admin, Map.of());
        byte[] pdf = reports.pdf(admin, reports.run(admin, r.getId()), "Report: tickets");
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        assertThatThrownBy(() -> reports.pdf(reader, reports.adHoc(admin, "tickets", Map.of()), "x")).as("export right is needed").isInstanceOf(CrmException.class);
    }

    @Test void aDashboardHoldsSavedReportsInOrderAndEachViewerSeesThemWithTheirOwnAccess() {
        CrmSavedReport a = saved(admin, Map.of("name", "Tickets", "section", "tickets", "shared", true)), b = saved(admin, Map.of("name", "Pipeline", "section", "pipeline", "shared", true));
        CrmDashboard d = dashboards.create(admin, Map.of("name", "Monday", "shared", true, "widgets", List.of(Map.of("reportId", b.getId(), "view", "BAR"), Map.of("reportId", a.getId(), "view", "table", "title", "Support queue"))));
        assertThat(d.getWidgets()).extracting(w -> w.get("title")).containsExactly("Pipeline", "Support queue");
        assertThat(d.getWidgets().get(1).get("view")).isEqualTo("TABLE");
        Map<String, Object> run = dashboards.run(other, d.getId());
        @SuppressWarnings("unchecked") List<Map<String, Object>> ws = (List<Map<String, Object>>) run.get("widgets");
        assertThat(ws).hasSize(2); assertThat(ws.get(0).get("title")).isEqualTo("Pipeline"); assertThat(ws.get(0).get("available")).isEqualTo(true); assertThat(ws.get(0).get("columns")).isNotNull();
        // a viewer who may not read a report's data sees it as unavailable, not as an empty table
        @SuppressWarnings("unchecked") List<Map<String, Object>> rws = (List<Map<String, Object>>) dashboards.run(new CrmContext.Ctx(workspaceId, "ro@a.com", CrmRole.READ_ONLY), d.getId()).get("widgets");
        assertThat(rws).allSatisfy(w -> assertThat(w.containsKey("available")).isTrue());
    }

    @Test void dashboardRulesAreEnforced() {
        CrmSavedReport mineOnly = saved(admin, Map.of("name", "Private", "section", "tickets"));
        assertThatThrownBy(() -> dashboards.create(other, Map.of("name", "X", "widgets", List.of(Map.of("reportId", mineOnly.getId()))))).as("cannot use someone else's private report").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> dashboards.create(admin, Map.of("name", " ", "widgets", List.of()))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> dashboards.create(admin, Map.of("name", "X", "widgets", List.of(Map.of("reportId", mineOnly.getId(), "view", "PIE"))))).isInstanceOf(CrmException.class);
        List<Map<String, String>> many = new java.util.ArrayList<>(); for (int i = 0; i < 13; i++) many.add(Map.of("reportId", mineOnly.getId()));
        assertThatThrownBy(() -> dashboards.create(admin, Map.of("name", "X", "widgets", many))).isInstanceOf(CrmException.class);
        CrmDashboard priv = dashboards.create(admin, Map.of("name", "Mine", "widgets", List.of(Map.of("reportId", mineOnly.getId()))));
        assertThatThrownBy(() -> dashboards.run(other, priv.getId())).as("a private dashboard is invisible to others").isInstanceOf(CrmException.class);
        assertThat(dashboards.list(other)).isEmpty();
        CrmDashboard shared = dashboards.create(admin, Map.of("name", "Shared", "shared", true, "widgets", List.of()));
        assertThatThrownBy(() -> dashboards.update(other, shared.getId(), Map.of("name", "Hijack"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> dashboards.remove(other, shared.getId())).isInstanceOf(CrmException.class);
        dashboards.remove(admin, shared.getId());
        assertThat(dashboards.list(admin)).extracting(CrmDashboard::getName).containsExactly("Mine");
        assertThat(dashboards.run(admin, priv.getId()).get("widgets")).isNotNull();
    }
}
