package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Customer success, automation and reports with the store mocked: what is checked is what each service decides and what it refuses. */
class CrmInsightsTest {
    CrmStore store; MongoTemplate mongo; CrmAudit audit;
    final CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "admin@a.com", CrmRole.CRM_ADMIN);
    final CrmContext.Ctx rep = new CrmContext.Ctx("orgA", "rep@a.com", CrmRole.SALES_REP);
    final CrmContext.Ctx cs = new CrmContext.Ctx("orgA", "cs@a.com", CrmRole.CUSTOMER_SUCCESS);

    @BeforeEach void setUp() { store = mock(CrmStore.class); mongo = mock(MongoTemplate.class); audit = mock(CrmAudit.class); when(store.mongo()).thenReturn(mongo); }

    private static <T> CrmStore.Scan<T> scan(List<T> l) { return new CrmStore.Scan<>(l, false); }

    // ── customer success ──
    private CrmCompany company(String id) { CrmCompany c = new CrmCompany(); c.setId(id); c.setName("ABC Technologies"); c.setType("CUSTOMER"); return c; }

    @Test void aRepCannotOpenCustomerSuccess() {
        assertThatThrownBy(() -> new CrmSuccess(store).overview(rep, null)).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void aCompanyWithNoRecordsIsUnknown_notGreen() {
        doReturn(scan(List.of())).when(store).scan(any(), any(), any(), any(), anyInt());
        doReturn(scan(List.of(company("c1")))).when(store).scan(eq(CrmCompany.class), any(), any(), any(), anyInt());
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) new CrmSuccess(store).overview(cs, null).get("accounts");
        assertThat(rows.get(0)).containsEntry("band", "UNKNOWN").containsEntry("score", null);
    }
    @Test void breachedTicketsAndAnExpiredContractShowUpAsReasons() {
        CrmTicket t = new CrmTicket(); t.setCompanyId("c1"); t.setStatus("OPEN"); t.setPriority("URGENT"); t.setCreatedAt(Instant.now().minusSeconds(86400));
        t.setResponseDueAt(Instant.now().minusSeconds(80000)); t.setResolutionDueAt(Instant.now().minusSeconds(70000));
        CrmContract k = new CrmContract(); k.setCompanyId("c1"); k.setStatus("ACTIVE"); k.setStartDate(LocalDate.now().minusYears(2)); k.setEndDate(LocalDate.now().minusDays(10)); k.setNoticeDays(60);
        doReturn(scan(List.of(company("c1")))).when(store).scan(eq(CrmCompany.class), any(), any(), any(), anyInt());
        doReturn(scan(List.of(t))).when(store).scan(eq(CrmTicket.class), any(), any(), any(), anyInt());
        doReturn(scan(List.of(k))).when(store).scan(eq(CrmContract.class), any(), any(), any(), anyInt());
        doReturn(scan(List.of())).when(store).scan(eq(CrmActivity.class), any(), any(), any(), anyInt());
        @SuppressWarnings("unchecked") Map<String, Object> out = new CrmSuccess(store).overview(cs, null);
        @SuppressWarnings("unchecked") Map<String, Object> row = ((List<Map<String, Object>>) out.get("accounts")).get(0);
        assertThat(row.get("band")).isEqualTo("RED");
        assertThat(row.get("reasons").toString()).contains("missed their response").contains("expired").contains("urgent");
        assertThat(row.get("contractState")).isEqualTo("EXPIRED");
    }
    @Test void aRoleThatCannotReadTicketsSaysTheyWereIgnored() {
        CrmContext.Ctx fin = new CrmContext.Ctx("orgA", "f@a.com", CrmRole.FINANCE);
        assertThatThrownBy(() -> new CrmSuccess(store).overview(fin, null)).isInstanceOf(CrmException.class); // finance has no HEALTH access at all
    }
    @Test void bandFilterKeepsOnlyThatBand() {
        doReturn(scan(List.of())).when(store).scan(any(), any(), any(), any(), anyInt());
        doReturn(scan(List.of(company("c1")))).when(store).scan(eq(CrmCompany.class), any(), any(), any(), anyInt());
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) new CrmSuccess(store).overview(cs, "RED").get("accounts");
        assertThat(rows).isEmpty();
    }

    // ── automation ──
    private CrmAutomationRule rule(String event, String field, String op, String value, String actionType, Map<String, String> params) {
        CrmAutomationRule r = new CrmAutomationRule(); r.setId("r1"); r.setName("Rule"); r.setEvent(event); r.setEnabled(true);
        if (field != null) { var c = new CrmAutomationRule.Cond(); c.setField(field); c.setOp(op); c.setValue(value); r.setConditions(List.of(c)); }
        var a = new CrmAutomationRule.Act(); a.setType(actionType); a.setParams(params); r.setActions(List.of(a));
        return r;
    }
    private CrmAutomation automation() { return new CrmAutomation(store, audit, mock(com.prowosma.backend.repository.TeamMemberRepository.class)); }

    @Test void onlyAdminsManageRules() {
        assertThatThrownBy(() -> automation().rules(rep)).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> automation().create(cs, Map.of())).isInstanceOf(CrmException.class);
    }
    @Test void aBadRuleIsExplainedAndNotSaved() {
        doReturn(rule("LEAD_CREATED", null, null, null, "CREATE_FOLLOW_UP", Map.of("subject", "", "dueInDays", "2"))).when(store).create(eq(CrmAutomationRule.class), any(), any());
        assertThatThrownBy(() -> automation().create(admin, Map.of())).isInstanceOf(CrmException.class).hasMessageContaining("subject");
        verify(store, never()).insert(any(), any(), any());
    }
    @Test void aTicketEventCannotCreateAFollowUp() {
        doReturn(rule("TICKET_CREATED", null, null, null, "CREATE_FOLLOW_UP", Map.of("subject", "Call", "dueInDays", "1"))).when(store).create(eq(CrmAutomationRule.class), any(), any());
        assertThatThrownBy(() -> automation().create(admin, Map.of())).hasMessageContaining("can't be created from a ticket event");
    }
    @Test void aMatchingRuleCreatesAFollowUpOnTheRecordAndLogsTheRun() {
        CrmDeal deal = new CrmDeal(); deal.setId("d1"); deal.setOwnerEmail("rep@a.com");
        when(store.facts(deal)).thenReturn(Map.of("stageId", "proposal", "ownerEmail", "rep@a.com", "amount", 1500000));
        when(mongo.find(any(Query.class), eq(CrmAutomationRule.class))).thenReturn(List.of(rule("DEAL_STAGE_CHANGED", "stageId", "EQUALS", "proposal", "CREATE_FOLLOW_UP", Map.of("subject", "Chase the proposal", "dueInDays", "3"))));
        automation().fire(admin, "DEAL_STAGE_CHANGED", "DEAL", "d1", deal);
        var act = org.mockito.ArgumentCaptor.forClass(CrmActivity.class);
        verify(mongo).insert(act.capture());
        assertThat(act.getValue().getLinks()).containsExactly("DEAL:d1");
        assertThat(act.getValue().getStatus()).isEqualTo("PLANNED");
        assertThat(act.getValue().getOwnerEmail()).isEqualTo("rep@a.com");
        assertThat(act.getValue().getSource()).isEqualTo("AUTOMATION");
        var run = org.mockito.ArgumentCaptor.forClass(CrmAutomationRun.class);
        verify(mongo).insert(run.capture());
        assertThat(run.getValue().getStatus()).isEqualTo("DONE");
    }
    @Test void aRuleThatDoesNotMatchDoesNothing() {
        CrmDeal deal = new CrmDeal(); deal.setId("d1");
        when(store.facts(deal)).thenReturn(Map.of("stageId", "discovery"));
        when(mongo.find(any(Query.class), eq(CrmAutomationRule.class))).thenReturn(List.of(rule("DEAL_STAGE_CHANGED", "stageId", "EQUALS", "proposal", "ADD_TAG", Map.of("tag", "x"))));
        automation().fire(admin, "DEAL_STAGE_CHANGED", "DEAL", "d1", deal);
        verify(mongo, never()).insert(any(Object.class));
        verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
    }
    @Test void aFailingActionIsRecordedAndNeverBreaksTheCaller() {
        CrmTicket t = new CrmTicket(); t.setId("t1");
        when(store.facts(t)).thenReturn(Map.of("priority", "URGENT"));
        when(mongo.find(any(Query.class), eq(CrmAutomationRule.class))).thenReturn(List.of(rule("TICKET_CREATED", "priority", "EQUALS", "URGENT", "ASSIGN_OWNER", Map.of("ownerEmail", "ghost@a.com"))));
        assertThatCode(() -> automation().fire(admin, "TICKET_CREATED", "TICKET", "t1", t)).doesNotThrowAnyException();
        var run = org.mockito.ArgumentCaptor.forClass(CrmAutomationRun.class);
        verify(mongo).insert(run.capture());
        assertThat(run.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(run.getValue().getMessage()).contains("isn't a member");
    }
    @Test void aBrokenDatabaseNeverBreaksTheCaller() {
        when(mongo.find(any(Query.class), eq(CrmAutomationRule.class))).thenThrow(new RuntimeException("down"));
        assertThatCode(() -> automation().fire(admin, "LEAD_CREATED", "LEAD", "l1", new CrmLead())).doesNotThrowAnyException();
    }

    // ── reports ──
    private CrmDeal deal(String stage, String amount, int prob, String status, String owner, LocalDate close) {
        CrmDeal d = new CrmDeal(); d.setPipelineId("p1"); d.setStageId(stage); d.setAmount(new BigDecimal(amount)); d.setCurrency("INR"); d.setProbability(prob); d.setStatus(status); d.setOwnerEmail(owner); d.setExpectedCloseDate(close); return d;
    }
    @Test void pipelineRowsAreByStageWithWeightedValue() {
        CrmPipeline p = new CrmPipeline(); p.setId("p1"); p.setStages(CrmPipelines.defaultStages());
        var rows = CrmReports.pipeline(p, List.of(deal("proposal", "1000000", 50, "OPEN", "a", null), deal("proposal", "200000", 50, "OPEN", "a", null), deal("discovery", "10", 25, "OPEN", "a", null)));
        var proposal = rows.stream().filter(r -> "Proposal".equals(r.get("stage"))).findFirst().orElseThrow();
        assertThat(proposal.get("count")).isEqualTo(2);
        assertThat(((Map<?, ?>) proposal.get("weighted")).get("INR")).isEqualTo(new BigDecimal("600000.00"));
        assertThat(rows).noneMatch(r -> "Closed won".equals(r.get("stage")));
    }
    @Test void winLossHasRateCycleOwnerAndReasons() {
        CrmDeal won = deal("won", "1500000", 100, "WON", "rep@a.com", null); won.setCreatedAt(Instant.parse("2027-01-01T00:00:00Z")); won.setActualCloseDate(LocalDate.of(2027, 1, 31));
        CrmDeal lost = deal("lost", "10", 0, "LOST", "rep@a.com", null); lost.setLostReason("Budget cut");
        CrmDeal lost2 = deal("lost", "10", 0, "LOST", "rep@a.com", null); lost2.setLostReason("budget cut ");
        Map<String, Object> w = CrmReports.winLoss(List.of(won, lost, lost2));
        assertThat(w.get("won")).isEqualTo(1L);
        assertThat((BigDecimal) w.get("winRatePct")).isEqualByComparingTo("33.3");
        assertThat(w.get("avgCycleDays")).isEqualTo(30.0);
        assertThat(w.get("lossReasons").toString()).contains("budget cut").contains("count=2");
    }
    @Test void leadSourcesShowConversion() {
        CrmLead a = new CrmLead(); a.setSource("REFERRAL"); a.setStatus("CONVERTED");
        CrmLead b = new CrmLead(); b.setSource("REFERRAL"); b.setStatus("NEW");
        var rows = CrmReports.leadSources(List.of(a, b));
        assertThat(rows.get(0)).containsEntry("source", "REFERRAL").containsEntry("leads", 2L);
        assertThat((BigDecimal) rows.get(0).get("conversionPct")).isEqualByComparingTo("50.0");
    }
    @SuppressWarnings("unchecked")
    @Test void aRoleWithoutDealAccessHasThoseSectionsNamedHiddenNotZeroed() {
        CrmContext.Ctx support = new CrmContext.Ctx("orgA", "s@a.com", CrmRole.SUPPORT_AGENT);
        doReturn(scan(List.of())).when(store).scan(any(), any(), any(), any(), anyInt());
        Map<String, Object> r = new CrmReports(store, mock(CrmPipelines.class)).summary(support);
        assertThat((List<String>) r.get("hidden")).contains("pipeline", "forecast", "winLoss", "leadSources", "renewals");
        assertThat(r).containsKey("tickets").doesNotContainKey("pipeline");
    }
}
