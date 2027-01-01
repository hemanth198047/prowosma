package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Business rules of quotes, contracts, tickets and articles, with the store mocked (what the rules decide is what is checked). */
class CrmCommercialTest {
    CrmStore store; CrmAudit audit; CrmDeals deals; CrmCommercial commercial; CrmServiceDesk desk;
    final CrmContext.Ctx rep = new CrmContext.Ctx("orgA", "rep@a.com", CrmRole.SALES_REP);
    final CrmContext.Ctx manager = new CrmContext.Ctx("orgA", "mgr@a.com", CrmRole.SALES_MANAGER);
    final CrmContext.Ctx agent = new CrmContext.Ctx("orgA", "agent@a.com", CrmRole.SUPPORT_AGENT);
    final CrmContext.Ctx reader = new CrmContext.Ctx("orgA", "ro@a.com", CrmRole.READ_ONLY);

    @BeforeEach void setUp() {
        store = mock(CrmStore.class); audit = mock(CrmAudit.class); deals = mock(CrmDeals.class);
        commercial = new CrmCommercial(store, audit, deals, mock(CrmPipelines.class));
        desk = new CrmServiceDesk(store, audit, mock(CrmAutomation.class));
        when(store.save(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(store.insert(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(store.nextNumber(any(), any())).thenReturn(7L);
    }

    private CrmQuote quote(String status) {
        CrmQuote q = new CrmQuote(); q.setId("q1"); q.setNumber("Q-2027-0007"); q.setStatus(status); q.setCurrency("INR"); q.setTotal(new BigDecimal("1770000")); q.setDealId("d1"); q.setCompanyId("c1");
        q.setApprovalRequestedBy("rep@a.com");
        return q;
    }
    private void stubQuote(CrmQuote q) { when(store.load(eq(CrmQuote.class), any(), eq(CrmObject.QUOTE), any(), eq("q1"), any())).thenReturn(q); }
    private void stubTicket(CrmTicket t) { when(store.load(eq(CrmTicket.class), any(), eq(CrmObject.TICKET), any(), eq("t1"), any())).thenReturn(t); }
    private static String code(Throwable t) { return ((CrmException) t).getCode(); }

    // ── quotes ──
    @Test void aRepCannotApprove() {
        assertThatThrownBy(() -> commercial.approve(rep, "q1")).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
        verifyNoInteractions(store);
    }
    @Test void nobodyApprovesTheirOwnQuote() {
        CrmQuote q = quote("PENDING_APPROVAL"); q.setApprovalRequestedBy("mgr@a.com"); stubQuote(q);
        assertThatThrownBy(() -> commercial.approve(manager, "q1")).isInstanceOf(CrmException.class).hasMessageContaining("can't approve a quote you submitted");
        assertThat(q.getStatus()).isEqualTo("PENDING_APPROVAL");
    }
    @Test void anotherApproverMovesItToApproved() {
        CrmQuote q = quote("PENDING_APPROVAL"); stubQuote(q);
        CrmQuote out = commercial.approve(manager, "q1");
        assertThat(out.getStatus()).isEqualTo("APPROVED");
        assertThat(out.getApprovedBy()).isEqualTo("mgr@a.com");
        verify(audit).record(eq(manager), eq("APPROVE"), eq("QUOTE"), eq("q1"), any(), any());
    }
    @Test void aVeryLargeDiscountNeedsTwoDifferentApprovers() {
        CrmQuote q = quote("PENDING_APPROVAL"); q.setApprovalsRequired(2); stubQuote(q);
        CrmContext.Ctx second = new CrmContext.Ctx("orgA", "mgr2@a.com", CrmRole.SALES_MANAGER);
        CrmQuote afterFirst = commercial.approve(manager, "q1");
        assertThat(afterFirst.getStatus()).isEqualTo("PENDING_APPROVAL");
        assertThat(afterFirst.getApprovals()).hasSize(1);
        assertThatThrownBy(() -> commercial.approve(manager, "q1")).isInstanceOf(CrmException.class).hasMessageContaining("already approved");
        CrmQuote afterSecond = commercial.approve(second, "q1");
        assertThat(afterSecond.getStatus()).isEqualTo("APPROVED");
        assertThat(afterSecond.getApprovals()).extracting(CrmQuote.Approval::getBy).containsExactly("mgr@a.com", "mgr2@a.com");
        assertThat(afterSecond.getApprovedBy()).isEqualTo("mgr2@a.com");
    }
    @Test void reopeningAQuoteClearsEveryApproval() {
        CrmQuote q = quote("PENDING_APPROVAL"); q.setApprovalsRequired(2); stubQuote(q);
        commercial.approve(manager, "q1");
        CrmQuote out = commercial.reopen(manager, "q1");
        assertThat(out.getApprovals()).isEmpty();
        assertThat(out.getStatus()).isEqualTo("DRAFT");
    }
    @Test void approvalsRequiredFollowTheThresholds_andNoSecondApproverUnlessConfigured() {
        BigDecimal second = new BigDecimal("30");
        assertThat(QuoteMath.approvalsRequired(new BigDecimal("15"), second)).isZero();
        assertThat(QuoteMath.approvalsRequired(new BigDecimal("15.01"), second)).isEqualTo(1);
        assertThat(QuoteMath.approvalsRequired(new BigDecimal("30"), second)).isEqualTo(1);
        assertThat(QuoteMath.approvalsRequired(new BigDecimal("30.01"), second)).isEqualTo(2);
        assertThat(QuoteMath.approvalsRequired(new BigDecimal("90"), null)).isEqualTo(1);   // nothing configured: one approval, as before
        assertThat(QuoteMath.approvalsRequired(null, second)).isZero();
    }
    @Test void theSecondApproverThresholdIsAWorkspaceSetting_onlyAnAdminChangesIt() {
        org.springframework.data.mongodb.core.MongoTemplate mongo = mock(org.springframework.data.mongodb.core.MongoTemplate.class);
        when(store.mongo()).thenReturn(mongo);
        CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "admin@a.com", CrmRole.CRM_ADMIN);
        assertThat(commercial.quoteSettings(manager).get("secondApprovalDiscountPct")).isNull();            // nothing set: one approval
        assertThatThrownBy(() -> commercial.setSecondApproval(manager, new BigDecimal("30"))).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> commercial.setSecondApproval(admin, new BigDecimal("15"))).isInstanceOf(CrmException.class).extracting("code").isEqualTo("INVALID");
        assertThatThrownBy(() -> commercial.setSecondApproval(admin, new BigDecimal("101"))).isInstanceOf(CrmException.class).extracting("code").isEqualTo("INVALID");
        commercial.setSecondApproval(admin, new BigDecimal("30"));
        org.mockito.ArgumentCaptor<CrmSettings> saved = org.mockito.ArgumentCaptor.forClass(CrmSettings.class);
        verify(mongo).save(saved.capture());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo("orgA");
        assertThat(saved.getValue().getSecondApprovalDiscountPct()).isEqualByComparingTo("30");
        // the saved value is what the workspace then uses
        when(mongo.findOne(any(org.springframework.data.mongodb.core.query.Query.class), eq(CrmSettings.class))).thenReturn(saved.getValue());
        assertThat((BigDecimal) commercial.quoteSettings(manager).get("secondApprovalDiscountPct")).isEqualByComparingTo("30");
        // clearing it goes back to one approval
        commercial.setSecondApproval(admin, null);
        verify(mongo, times(2)).save(any(CrmSettings.class));
    }
    @Test void onlyAQuoteWaitingForApprovalCanBeApprovedOrRejected() {
        stubQuote(quote("DRAFT"));
        assertThatThrownBy(() -> commercial.approve(manager, "q1")).extracting(e -> code(e)).isEqualTo("BAD_STATE");
        assertThatThrownBy(() -> commercial.reject(manager, "q1", "no")).extracting(e -> code(e)).isEqualTo("BAD_STATE");
    }
    @Test void rejectingNeedsAReason() {
        stubQuote(quote("PENDING_APPROVAL"));
        assertThatThrownBy(() -> commercial.reject(manager, "q1", " ")).extracting(e -> code(e)).isEqualTo("INVALID");
    }
    @Test void aQuoteWithABigDiscountCannotBeSentUntilApproved() {
        CrmQuote q = quote("PENDING_APPROVAL"); q.setNeedsApproval(true); stubQuote(q);
        assertThatThrownBy(() -> commercial.markSent(rep, "q1")).isInstanceOf(CrmException.class).hasMessageContaining("needs approval");
    }
    @Test void anApprovedQuoteCanBeSent_butNotOnceExpired() {
        CrmQuote q = quote("APPROVED"); stubQuote(q);
        assertThat(commercial.markSent(rep, "q1").getStatus()).isEqualTo("SENT");
        CrmQuote old = quote("APPROVED"); old.setValidUntil(LocalDate.now().minusDays(1)); stubQuote(old);
        assertThatThrownBy(() -> commercial.markSent(rep, "q1")).extracting(e -> code(e)).isEqualTo("EXPIRED");
    }
    @Test void acceptingNeedsASentQuote_andDecliningNeedsAReason() {
        stubQuote(quote("DRAFT"));
        assertThatThrownBy(() -> commercial.decide(rep, "q1", true, null)).extracting(e -> code(e)).isEqualTo("BAD_STATE");
        stubQuote(quote("SENT"));
        assertThatThrownBy(() -> commercial.decide(rep, "q1", false, "")).extracting(e -> code(e)).isEqualTo("INVALID");
    }
    @Test void anExpiredSentQuoteCannotBeAccepted() {
        CrmQuote q = quote("SENT"); q.setValidUntil(LocalDate.now().minusDays(2)); stubQuote(q);
        assertThatThrownBy(() -> commercial.decide(rep, "q1", true, null)).isInstanceOf(CrmException.class).hasMessageContaining("expired");
    }
    @Test void acceptingMovesTheDealAmountToTheQuoteTotal() {
        stubQuote(quote("SENT"));
        CrmDeal d = new CrmDeal(); d.setId("d1"); d.setStatus("OPEN"); d.setCurrency("INR");
        when(deals.get(any(), eq("d1"))).thenReturn(d);
        commercial.decide(rep, "q1", true, null);
        verify(deals).update(any(), eq("d1"), eq(Map.of("amount", new BigDecimal("1770000"))));
    }
    @Test void aSentQuoteCannotBeEditedUntilReopened() {
        stubQuote(quote("SENT"));
        assertThatThrownBy(() -> commercial.updateQuote(rep, "q1", Map.of("title", "x"))).extracting(e -> code(e)).isEqualTo("QUOTE_LOCKED");
    }
    @Test void reopeningClearsTheApproval() {
        CrmQuote q = quote("APPROVED"); q.setApprovedBy("mgr@a.com"); stubQuote(q);
        CrmQuote out = commercial.reopen(rep, "q1");
        assertThat(out.getStatus()).isEqualTo("DRAFT");
        assertThat(out.getApprovedBy()).isNull();
    }

    // ── contracts ──
    @Test void aContractNeedsAnAcceptedQuote_andOnlyOne() {
        stubQuote(quote("SENT"));
        assertThatThrownBy(() -> commercial.createFromQuote(manager, "q1", Map.of("startDate", "2027-04-01"))).extracting(e -> code(e)).isEqualTo("QUOTE_NOT_ACCEPTED");
        CrmQuote done = quote("ACCEPTED"); done.setContractId("k1"); stubQuote(done);
        assertThatThrownBy(() -> commercial.createFromQuote(manager, "q1", Map.of("startDate", "2027-04-01"))).extracting(e -> code(e)).isEqualTo("ALREADY_HAS_CONTRACT");
    }
    @Test void aContractTakesItsValueAndEndDateFromTheQuoteAndTerm() {
        CrmQuote q = quote("ACCEPTED"); stubQuote(q);
        CrmContract c = commercial.createFromQuote(manager, "q1", Map.of("startDate", "2027-04-01", "termMonths", 12, "value", 1, "companyId", "evil"));
        assertThat(c.getValue()).isEqualByComparingTo("1770000");
        assertThat(c.getCompanyId()).isEqualTo("c1");
        assertThat(c.getEndDate()).isEqualTo(LocalDate.of(2028, 3, 31));
        assertThat(c.getNumber()).matches("C-\\d{4}-0007");
        assertThat(q.getContractId()).isEqualTo(c.getId());
    }
    @Test void aRepCannotCreateAContract() {
        assertThatThrownBy(() -> commercial.createFromQuote(rep, "q1", Map.of("startDate", "2027-04-01"))).extracting(e -> code(e)).isEqualTo("FORBIDDEN");
    }
    @Test void aBadStartDateOrTermIsExplained() {
        stubQuote(quote("ACCEPTED"));
        assertThatThrownBy(() -> commercial.createFromQuote(manager, "q1", Map.of())).isInstanceOf(CrmException.class).hasMessageContaining("start date");
        assertThatThrownBy(() -> commercial.createFromQuote(manager, "q1", Map.of("startDate", "2027-04-01", "termMonths", 0))).isInstanceOf(CrmException.class).hasMessageContaining("1 to 120");
    }
    private CrmContract contract(LocalDate start, LocalDate end) {
        CrmContract c = new CrmContract(); c.setId("k1"); c.setTitle("ABC licence"); c.setCompanyId("c1"); c.setValue(new BigDecimal("1770000")); c.setCurrency("INR"); c.setStartDate(start); c.setEndDate(end); c.setNoticeDays(60); return c;
    }
    private void stubContract(CrmContract c) { when(store.load(eq(CrmContract.class), any(), eq(CrmObject.CONTRACT), any(), eq("k1"), any())).thenReturn(c); }
    @Test void renewalIsRefusedTooEarlyAndAllowedWhenDue() {
        stubContract(contract(LocalDate.now().minusMonths(2), LocalDate.now().plusMonths(10)));
        assertThatThrownBy(() -> commercial.startRenewal(manager, "k1")).extracting(e -> code(e)).isEqualTo("TOO_EARLY");
        CrmContract due = contract(LocalDate.now().minusMonths(11), LocalDate.now().plusDays(20)); stubContract(due);
        CrmDeal d = new CrmDeal(); d.setId("d9"); when(deals.create(any(), any())).thenReturn(d);
        assertThat(commercial.startRenewal(manager, "k1").getId()).isEqualTo("d9");
        assertThat(due.getRenewalDealId()).isEqualTo("d9");
        assertThatThrownBy(() -> commercial.startRenewal(manager, "k1")).extracting(e -> code(e)).isEqualTo("RENEWAL_EXISTS");
    }
    @Test void terminatingNeedsAReason_andCannotBeDoneTwice() {
        stubContract(contract(LocalDate.now().minusMonths(1), LocalDate.now().plusMonths(11)));
        assertThatThrownBy(() -> commercial.terminate(manager, "k1", "")).extracting(e -> code(e)).isEqualTo("INVALID");
        CrmContract c = commercial.terminate(manager, "k1", "Customer left");
        assertThat(c.getState()).isEqualTo("TERMINATED");
        assertThatThrownBy(() -> commercial.terminate(manager, "k1", "again")).extracting(e -> code(e)).isEqualTo("TERMINATED");
    }

    // ── tickets ──
    private CrmTicket ticket(String status) {
        CrmTicket t = new CrmTicket(); t.setId("t1"); t.setStatus(status); t.setPriority("HIGH"); t.setCreatedAt(Instant.now().minusSeconds(60));
        t.setResponseDueAt(Instant.now().plusSeconds(3600)); t.setResolutionDueAt(Instant.now().plusSeconds(86400)); return t;
    }
    @Test void resolvingNeedsAnExplanation_andClosingNeedsResolved() {
        stubTicket(ticket("IN_PROGRESS"));
        assertThatThrownBy(() -> desk.setStatus(agent, "t1", "RESOLVED", " ")).extracting(e -> code(e)).isEqualTo("INVALID");
        assertThatThrownBy(() -> desk.setStatus(agent, "t1", "CLOSED", null)).extracting(e -> code(e)).isEqualTo("NOT_RESOLVED");
        assertThat(desk.setStatus(agent, "t1", "RESOLVED", "Reset the licence key").getResolvedAt()).isNotNull();
    }
    @Test void aClosedTicketCanOnlyBeReopened() {
        stubTicket(ticket("CLOSED"));
        assertThatThrownBy(() -> desk.setStatus(agent, "t1", "IN_PROGRESS", null)).extracting(e -> code(e)).isEqualTo("CLOSED");
        assertThat(desk.setStatus(agent, "t1", "OPEN", null).getStatus()).isEqualTo("OPEN");
        assertThatThrownBy(() -> { stubTicket(ticket("CLOSED")); desk.comment(agent, "t1", "hi", false); }).extracting(e -> code(e)).isEqualTo("CLOSED");
    }
    @Test void aPublicReplyIsTheFirstResponse_anInternalNoteIsNot() {
        CrmTicket t = ticket("OPEN"); stubTicket(t);
        desk.comment(agent, "t1", "Checking this note", true);
        assertThat(t.getFirstResponseAt()).isNull();
        desk.comment(agent, "t1", "Hello, we are on it", false);
        assertThat(t.getFirstResponseAt()).isNotNull();
        assertThat(t.getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(t.getResponseState()).isEqualTo("MET");
        assertThat(t.getComments()).hasSize(2);
    }
    @Test void timeWaitingOnTheCustomerPushesTheDeadlineBack() {
        CrmTicket t = ticket("WAITING_CUSTOMER"); t.setWaitingSince(Instant.now().minusSeconds(7200));
        Instant before = t.getResolutionDueAt(); stubTicket(t);
        desk.setStatus(agent, "t1", "IN_PROGRESS", null);
        assertThat(t.getPausedSeconds()).isBetween(7195L, 7210L);
        assertThat(t.getResolutionDueAt()).isAfter(before.plusSeconds(7190));
        assertThat(t.getWaitingSince()).isNull();
    }
    @Test void aTicketPastItsDueTimeIsBreached() {
        CrmTicket t = ticket("OPEN"); t.setResolutionDueAt(Instant.now().minusSeconds(5)); stubTicket(t);
        assertThat(desk.ticket(agent, "t1").getResolutionState()).isEqualTo("BREACHED");
    }
    @Test void aRepCannotCreateTickets() {
        assertThatThrownBy(() -> desk.create(rep, Map.of("subject", "x"))).extracting(e -> code(e)).isEqualTo("FORBIDDEN");
    }
    @Test void aTicketNeedsASubjectAndAValidPriority() {
        doReturn(new CrmTicket()).when(store).create(eq(CrmTicket.class), any(), any());
        assertThatThrownBy(() -> desk.create(agent, Map.of("subject", " "))).isInstanceOf(CrmException.class).hasMessageContaining("subject");
        CrmTicket bad = new CrmTicket(); bad.setSubject("Login fails"); bad.setPriority("PANIC");
        doReturn(bad).when(store).create(eq(CrmTicket.class), any(), any());
        assertThatThrownBy(() -> desk.create(agent, Map.of("subject", "Login fails"))).isInstanceOf(CrmException.class).hasMessageContaining("Priority");
    }

    // ── knowledge base ──
    @Test void aShortArticleCannotBePublished() {
        CrmArticle a = new CrmArticle(); a.setId("a1"); a.setBody("too short");
        when(store.load(eq(CrmArticle.class), any(), eq(CrmObject.KNOWLEDGE), any(), eq("a1"), any())).thenReturn(a);
        assertThatThrownBy(() -> desk.setPublished(agent, "a1", true)).isInstanceOf(CrmException.class).hasMessageContaining("before publishing");
        a.setBody("Open Settings, choose Licences, and press Reset key. The new key arrives by email.");
        assertThat(desk.setPublished(agent, "a1", true).getStatus()).isEqualTo("PUBLISHED");
    }
    @Test void readersDoNotSeeDraftArticles() {
        CrmArticle a = new CrmArticle(); a.setId("a1"); a.setStatus("DRAFT");
        when(store.load(eq(CrmArticle.class), any(), eq(CrmObject.KNOWLEDGE), any(), eq("a1"), any())).thenReturn(a);
        assertThatThrownBy(() -> desk.article(reader, "a1")).extracting(e -> code(e)).isEqualTo("NOT_FOUND");
        assertThat(desk.article(agent, "a1")).isSameAs(a);
    }
    // ── named approver chains (CRM-009) ──
    @Test void aNamedStepOnlyAcceptsItsNamedApprovers() {
        CrmQuote q = quote("PENDING_APPROVAL"); q.setApprovalsRequired(2);
        CrmQuote.Stage s1 = new CrmQuote.Stage(); s1.setName("Approval"); s1.setApprovers(new java.util.ArrayList<>(java.util.List.of("mgr@a.com")));
        CrmQuote.Stage s2 = new CrmQuote.Stage(); s2.setName("Director"); s2.setApprovers(new java.util.ArrayList<>(java.util.List.of("dir@a.com")));
        q.setApprovalStages(new java.util.ArrayList<>(java.util.List.of(s1, s2))); stubQuote(q);
        CrmContext.Ctx other = new CrmContext.Ctx("orgA", "other@a.com", CrmRole.SALES_MANAGER);
        CrmContext.Ctx dir = new CrmContext.Ctx("orgA", "dir@a.com", CrmRole.SALES_MANAGER);
        assertThatThrownBy(() -> commercial.approve(other, "q1")).isInstanceOf(CrmException.class).hasMessageContaining("mgr@a.com");
        assertThat(commercial.approve(manager, "q1").getStatus()).isEqualTo("PENDING_APPROVAL");
        assertThatThrownBy(() -> commercial.approve(manager, "q1")).isInstanceOf(CrmException.class);   // not the director, and already approved
        CrmQuote done = commercial.approve(dir, "q1");
        assertThat(done.getStatus()).isEqualTo("APPROVED");
        assertThat(done.getApprovals()).extracting(CrmQuote.Approval::getStage).containsExactly(0, 1);
    }
    @Test void onlyAnAdminSetsTheChain_andLevelsMustRise() {
        org.springframework.data.mongodb.core.MongoTemplate mongo = mock(org.springframework.data.mongodb.core.MongoTemplate.class);
        when(store.mongo()).thenReturn(mongo);
        CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "admin@a.com", CrmRole.CRM_ADMIN);
        Map<String, Object> ok = Map.of("firstApprovers", java.util.List.of("Mgr@a.com"), "levels", java.util.List.of(Map.of("name", "Director", "fromDiscountPct", 30, "approvers", java.util.List.of("dir@a.com"))));
        assertThatThrownBy(() -> commercial.setQuoteChain(manager, ok)).extracting(e -> code(e)).isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> commercial.setQuoteChain(admin, Map.of("levels", java.util.List.of(Map.of("name", "X", "fromDiscountPct", 10, "approvers", java.util.List.of("a@a.com")))))).extracting(e -> code(e)).isEqualTo("INVALID");
        assertThatThrownBy(() -> commercial.setQuoteChain(admin, Map.of("levels", java.util.List.of(Map.of("name", "X", "fromDiscountPct", 40, "approvers", java.util.List.of()))))).extracting(e -> code(e)).isEqualTo("INVALID");
        assertThatThrownBy(() -> commercial.setQuoteChain(admin, Map.of("firstApprovers", java.util.List.of("not-an-email")))).extracting(e -> code(e)).isEqualTo("INVALID");
        commercial.setQuoteChain(admin, ok);
        org.mockito.ArgumentCaptor<CrmSettings> saved = org.mockito.ArgumentCaptor.forClass(CrmSettings.class);
        verify(mongo).save(saved.capture());
        assertThat(saved.getValue().getQuoteFirstApprovers()).containsExactly("mgr@a.com");
        assertThat(saved.getValue().getQuoteLevels()).hasSize(1);
    }
}
