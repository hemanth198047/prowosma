package com.prowosma.backend.crm.app;

import com.mongodb.client.result.UpdateResult;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.model.TeamMember;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

/** Merge of leads and deals, report tables and saved reports, price books, territories, partners, e-mail, acceptance links, calendar and accounting files (store mocked). */
class CrmMoreToolsTest {
    CrmStore store; MongoTemplate mongo; CrmAudit audit;
    final CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "boss@a.com", CrmRole.CRM_ADMIN);
    final CrmContext.Ctx manager = new CrmContext.Ctx("orgA", "mgr@a.com", CrmRole.SALES_MANAGER);
    final CrmContext.Ctx rep = new CrmContext.Ctx("orgA", "rep@a.com", CrmRole.SALES_REP);
    final CrmContext.Ctx support = new CrmContext.Ctx("orgA", "sup@a.com", CrmRole.SUPPORT_AGENT);
    final CrmContext.Ctx finance = new CrmContext.Ctx("orgA", "fin@a.com", CrmRole.FINANCE);

    @BeforeEach void setUp() {
        store = mock(CrmStore.class); mongo = mock(MongoTemplate.class); audit = mock(CrmAudit.class);
        when(store.mongo()).thenReturn(mongo);
        when(store.save(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(store.insert(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
        UpdateResult ur = mock(UpdateResult.class); when(ur.getModifiedCount()).thenReturn(1L);
        when(mongo.updateMulti(any(Query.class), any(), any(Class.class))).thenReturn(ur);
        when(mongo.updateFirst(any(Query.class), any(), any(Class.class))).thenReturn(ur);
        when(mongo.find(any(Query.class), any(Class.class))).thenReturn(List.of());
    }
    private static String code(Throwable t) { return ((CrmException) t).getCode(); }

    // ── merge leads and deals ──
    private static CrmLead lead(String id, String status) { CrmLead l = new CrmLead(); l.setId(id); l.setStatus(status); l.setDisplayName(id); return l; }
    private static CrmDeal deal(String id, String status, String company) { CrmDeal d = new CrmDeal(); d.setId(id); d.setStatus(status); d.setCompanyId(company); d.setName(id); return d; }

    @Test void leadsMergeFillGapsMoveActivityAndArchiveTheDuplicate() {
        CrmLead s = lead("s", "NEW"), d = lead("d", "NEW"); d.setPhone("+91 98765 43210"); d.setPhoneKey("9876543210"); d.setTags(new ArrayList<>(List.of("event"))); d.setJobTitle("CTO");
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        CrmActivity a = new CrmActivity(); a.setId("a1"); a.setLinks(new ArrayList<>(List.of("LEAD:d")));
        when(mongo.find(any(Query.class), eq(CrmActivity.class))).thenReturn(List.of(a));
        assertThat(new CrmMerge(store, audit).mergeLeads(admin, "s", "d")).containsEntry("merged", true);
        assertThat(s.getPhone()).isNotNull(); assertThat(s.getJobTitle()).isEqualTo("CTO"); assertThat(s.getTags()).contains("event");
        assertThat(d.isArchived()).isTrue(); assertThat(d.getMergedInto()).isEqualTo("s");
        ArgumentCaptor<Update> u = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(any(Query.class), u.capture(), eq(CrmActivity.class));
        assertThat(u.getValue().getUpdateObject().toString()).contains("LEAD:s").doesNotContain("LEAD:d");
    }
    @Test void aConvertedLeadCannotBeMergedAndNeitherCanSomeoneWithOnlyOwnAccess() {
        CrmLead s = lead("s", "NEW"), d = lead("d", "CONVERTED");
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        assertThatThrownBy(() -> new CrmMerge(store, audit).mergeLeads(admin, "s", "d")).extracting("code").isEqualTo("ALREADY_CONVERTED");
        assertThatThrownBy(() -> new CrmMerge(store, audit).mergeLeads(rep, "s", "d")).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void leadDuplicatesIgnoreConvertedLeadsByQueryAndGroupByEmailOrPhone() {
        CrmLead a = lead("1", "NEW"); a.setEmail("p@x.com"); CrmLead b = lead("2", "NEW"); b.setEmail("p@x.com"); CrmLead c = lead("3", "NEW"); c.setEmail("z@x.com");
        when(store.scan(eq(CrmLead.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(a, b, c), false));
        var g = new CrmMerge(store, audit).duplicates(admin, "leads");
        assertThat(g).hasSize(1); assertThat(g.get(0)).extracting(x -> x.get("id")).containsExactlyInAnyOrder("1", "2");
    }
    @Test void dealsMoveQuotesContractsTicketsAndActivityAndKeepTheSurvivorsAmount() {
        CrmDeal s = deal("s", "OPEN", "c1"), d = deal("d", "OPEN", null); s.setAmount(new BigDecimal("100")); d.setAmount(new BigDecimal("999")); d.setContactIds(new ArrayList<>(List.of("k1"))); d.setRisks(new ArrayList<>(List.of("budget")));
        when(store.load(eq(CrmDeal.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmDeal.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        new CrmMerge(store, audit).mergeDeals(manager, "s", "d");
        assertThat(s.getAmount()).isEqualByComparingTo("100"); assertThat(s.getContactIds()).containsExactly("k1"); assertThat(s.getRisks()).containsExactly("budget");
        verify(mongo, times(3)).updateMulti(any(Query.class), any(), any(Class.class));      // quotes, contracts, tickets
        assertThat(d.getMergedInto()).isEqualTo("s"); assertThat(d.isArchived()).isTrue();
        verify(audit).record(eq(manager), eq("MERGE"), eq("DEAL"), eq("s"), any(), any());
    }
    @Test void closedOrCrossCompanyDealsAreRefused() {
        when(store.load(eq(CrmDeal.class), any(), any(), any(), eq("s"), any())).thenReturn(deal("s", "OPEN", "c1"));
        when(store.load(eq(CrmDeal.class), any(), any(), any(), eq("d"), any())).thenReturn(deal("d", "WON", "c1"));
        assertThatThrownBy(() -> new CrmMerge(store, audit).mergeDeals(admin, "s", "d")).extracting("code").isEqualTo("DEAL_CLOSED");
        when(store.load(eq(CrmDeal.class), any(), any(), any(), eq("d"), any())).thenReturn(deal("d", "OPEN", "c2"));
        assertThatThrownBy(() -> new CrmMerge(store, audit).mergeDeals(admin, "s", "d")).extracting("code").isEqualTo("DIFFERENT_COMPANY");
    }

    // ── reports ──
    private CrmReportTables tables() {
        CrmPipelines p = mock(CrmPipelines.class);
        CrmPipeline pl = new CrmPipeline(); pl.setId("p1");
        CrmPipeline.Stage st = new CrmPipeline.Stage(); st.setId("q"); st.setName("Qualification"); st.setOrder(1); st.setType("OPEN"); pl.getStages().add(st);
        when(p.defaultOf(any())).thenReturn(pl);
        return new CrmReportTables(store, p);
    }
    private static CrmDeal open(String owner, String amount, LocalDate close) { CrmDeal d = deal(UUID.randomUUID().toString(), "OPEN", "c1"); d.setOwnerEmail(owner); d.setAmount(new BigDecimal(amount)); d.setCurrency("INR"); d.setStageId("q"); d.setPipelineId("p1"); d.setProbability(50); d.setExpectedCloseDate(close); return d; }

    @Test void filtersAreChecked() {
        assertThat(CrmReportTables.filterProblem(Map.of("owner", "a@x.com", "from", "2027-01-01", "to", "2027-03-31"))).isNull();
        assertThat(CrmReportTables.filterProblem(Map.of("colour", "red"))).contains("isn't a report filter");
        assertThat(CrmReportTables.filterProblem(Map.of("from", "01/01/2027"))).contains("2027-03-31");
        assertThat(CrmReportTables.filterProblem(Map.of("from", "2027-04-01", "to", "2027-03-01"))).contains("after");
    }
    @Test void aPipelineTableHonoursTheOwnerFilterAndWritesMoneyPerCurrency() {
        when(store.scan(eq(CrmDeal.class), any(), eq(CrmObject.DEAL), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(open("a@x.com", "1000", null), open("b@x.com", "500", null)), false));
        var t = tables().table(manager, "pipeline", Map.of("owner", "a@x.com"));
        assertThat(t.columns()).containsExactly("Stage", "Deals", "Total", "Weighted");
        assertThat(t.rows()).containsExactly(List.of("Qualification", "1", "INR 1000", "INR 500.00"));
    }
    @Test void aRepSeesOnlyTheirScopeAndTheTableSaysSo() {
        when(store.scan(eq(CrmDeal.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(), false));
        assertThat(tables().table(rep, "pipeline", Map.of()).notes()).anyMatch(n -> n.contains("only the records you own"));
        assertThatThrownBy(() -> tables().table(support, "pipeline", Map.of())).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> tables().table(admin, "nonsense", Map.of())).hasMessageContaining("Choose a report");
    }
    @Test void leadSourcesFilterByCreatedDate() {
        CrmLead in = lead("1", "CONVERTED"); in.setSource("WEBSITE"); in.setCreatedAt(Instant.parse("2027-02-10T00:00:00Z"));
        CrmLead out = lead("2", "NEW"); out.setSource("WEBSITE"); out.setCreatedAt(Instant.parse("2026-01-10T00:00:00Z"));
        when(store.scan(eq(CrmLead.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(in, out), false));
        var t = tables().table(admin, "leadSources", Map.of("from", "2027-01-01"));
        assertThat(t.rows()).hasSize(1); assertThat(t.rows().get(0).get(1)).isEqualTo("1");
    }
    @Test void csvNeedsTheExportRightAndIsAudited() {
        when(store.scan(eq(CrmDeal.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(open("a@x.com", "1000", null)), false));
        CrmSavedReports r = new CrmSavedReports(store, audit, tables());
        var table = r.adHoc(manager, "pipeline", Map.of());
        assertThatThrownBy(() -> r.csv(rep, table)).extracting("code").isEqualTo("FORBIDDEN");
        String csv = r.csv(manager, table);
        assertThat(csv).startsWith("Stage,Deals,Total,Weighted").contains("Qualification");
        verify(audit).record(eq(manager), eq("EXPORT"), eq("REPORT"), eq("pipeline"), any(), any());
    }
    @Test void savedReportsAreCheckedPrivateUnlessSharedAndOnlyEditableByTheirOwner() {
        CrmSavedReports r = new CrmSavedReports(store, audit, tables());
        doReturn(saved("x", "nonsense", false, "mgr@a.com")).when(store).create(eq(CrmSavedReport.class), any(), any());
        assertThatThrownBy(() -> r.create(manager, Map.of())).hasMessageContaining("Choose a report");
        CrmSavedReport bad = saved("x", "pipeline", false, "mgr@a.com"); bad.setFilters(new LinkedHashMap<>(Map.of("from", "nope")));
        doReturn(bad).when(store).create(eq(CrmSavedReport.class), any(), any());
        assertThatThrownBy(() -> r.create(manager, Map.of())).hasMessageContaining("2027-03-31");
        CrmSavedReport ok = saved("Pipeline for Priya", "pipeline", true, null); ok.setFilters(new LinkedHashMap<>(Map.of("owner", "priya@a.com", "to", "")));
        doReturn(ok).when(store).create(eq(CrmSavedReport.class), any(), any());
        when(mongo.insert(any(CrmSavedReport.class))).thenAnswer(i -> i.getArgument(0));
        CrmSavedReport made = r.create(manager, Map.of());
        assertThat(made.getOwnerEmail()).isEqualTo("mgr@a.com"); assertThat(made.getFilters()).containsOnlyKeys("owner");
        CrmSavedReport theirs = saved("Theirs", "pipeline", true, "other@a.com"); theirs.setId("r1");
        when(mongo.findOne(any(Query.class), eq(CrmSavedReport.class))).thenReturn(theirs);
        assertThatThrownBy(() -> r.update(manager, "r1", Map.of("name", "Mine now"))).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> r.remove(manager, "r1")).extracting("code").isEqualTo("FORBIDDEN");
        CrmSavedReport priv = saved("Private", "pipeline", false, "other@a.com");
        when(mongo.findOne(any(Query.class), eq(CrmSavedReport.class))).thenReturn(priv);
        assertThatThrownBy(() -> r.run(manager, "r1")).extracting("code").isEqualTo("NOT_FOUND");      // someone else's private report doesn't exist for you
    }
    @Test void aSharedReportIsHiddenFromRolesThatCannotReadItsData() {
        CrmSavedReport shared = saved("Sales", "pipeline", true, "mgr@a.com");
        when(mongo.find(any(Query.class), eq(CrmSavedReport.class))).thenReturn(List.of(shared));
        CrmSavedReports r = new CrmSavedReports(store, audit, tables());
        assertThat(r.list(support)).isEmpty(); assertThat(r.list(manager)).hasSize(1);
    }
    private static CrmSavedReport saved(String name, String section, boolean shared, String owner) { CrmSavedReport r = new CrmSavedReport(); r.setName(name); r.setSection(section); r.setShared(shared); r.setOwnerEmail(owner); return r; }

    // ── price books ──
    private static CrmProduct product(String id, String price) { CrmProduct p = new CrmProduct(); p.setId(id); p.setName("Product " + id); p.setCurrency("INR"); p.setUnitPrice(new BigDecimal(price)); return p; }
    @Test void aBookOverridesListPriceOnlyForProductsItLists() {
        CrmPriceBook b = new CrmPriceBook(); CrmPriceBook.Entry e = new CrmPriceBook.Entry(); e.setProductId("p1"); e.setUnitPrice(new BigDecimal("80")); b.getEntries().add(e);
        assertThat(CrmPriceBooks.priceFor(b, product("p1", "100"))).isEqualByComparingTo("80");
        assertThat(CrmPriceBooks.priceFor(b, product("p2", "100"))).isEqualByComparingTo("100");
        assertThat(CrmPriceBooks.priceFor(null, product("p1", "100"))).isEqualByComparingTo("100");
    }
    @Test void aPriceBookIsCheckedAgainstItsProductsAndCurrency() {
        CrmPriceBooks books = new CrmPriceBooks(store, audit);
        CrmPriceBook b = new CrmPriceBook(); b.setName("Partners"); CrmPriceBook.Entry e = new CrmPriceBook.Entry(); e.setProductId("p1"); e.setUnitPrice(new BigDecimal("80")); b.getEntries().add(e);
        doReturn(b).when(store).create(eq(CrmPriceBook.class), any(), any());
        CrmProduct usd = product("p1", "100"); usd.setCurrency("USD");
        when(store.loadForLink(eq(CrmProduct.class), any(), any(), eq("p1"), any())).thenReturn(usd);
        assertThatThrownBy(() -> books.create(manager, Map.of())).hasMessageContaining("priced in USD");
        when(store.loadForLink(eq(CrmProduct.class), any(), any(), eq("p1"), any())).thenReturn(product("p1", "100"));
        assertThat(books.create(manager, Map.of()).getEntries().get(0).getUnitPrice()).isEqualByComparingTo("80.00");
        b.getEntries().add(e);
        assertThatThrownBy(() -> books.create(manager, Map.of())).hasMessageContaining("once");
        assertThatThrownBy(() -> books.create(rep, Map.of())).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void aQuoteUsingABookIsPricedFromIt() {
        CrmCommercial commercial = new CrmCommercial(store, audit, mock(CrmDeals.class), mock(CrmPipelines.class));
        CrmQuote q = new CrmQuote(); q.setId("q1"); q.setStatus("DRAFT"); q.setCurrency("INR"); q.setPriceBookId("b1");
        CrmQuote.Line l = new CrmQuote.Line(); l.setProductId("p1"); l.setQuantity(new BigDecimal("10")); q.getLines().add(l);
        when(store.load(eq(CrmQuote.class), any(), any(), any(), eq("q1"), any())).thenReturn(q);
        when(store.loadForLink(eq(CrmProduct.class), any(), any(), eq("p1"), any())).thenReturn(product("p1", "100"));
        CrmPriceBook b = new CrmPriceBook(); b.setName("Partners"); b.setCurrency("INR"); CrmPriceBook.Entry e = new CrmPriceBook.Entry(); e.setProductId("p1"); e.setUnitPrice(new BigDecimal("80")); b.getEntries().add(e);
        when(store.loadForLink(eq(CrmPriceBook.class), any(), any(), eq("b1"), any())).thenReturn(b);
        CrmQuote out = commercial.submit(manager, "q1");
        assertThat(out.getLines().get(0).getUnitPrice()).isEqualByComparingTo("80");
        assertThat(out.getSubtotal()).isEqualByComparingTo("800");
        b.setActive(false);
        q.setStatus("DRAFT");
        assertThatThrownBy(() -> commercial.submit(manager, "q1")).hasMessageContaining("switched off");
    }

    // ── territories ──
    TeamMemberRepository members;
    private CrmTerritories territories(boolean memberOk) { members = mock(TeamMemberRepository.class); when(members.findAllByEmailAndOrganizationId(anyString(), anyString())).thenReturn(memberOk ? List.of(new TeamMember()) : List.of()); return new CrmTerritories(store, audit, members); }
    private static CrmTerritory terr(String id, int pr, List<String> countries, String... owners) { CrmTerritory t = new CrmTerritory(); t.setId(id); t.setName("T" + id); t.setPriority(pr); t.setCountries(new ArrayList<>(countries)); t.setOwners(new ArrayList<>(List.of(owners))); return t; }

    @Test void territoriesAreAdminOnlyAndOwnersMustBeMembers() {
        assertThatThrownBy(() -> territories(true).list(rep)).extracting("code").isEqualTo("FORBIDDEN");
        doReturn(terr("1", 10, List.of("India"), "ghost@a.com")).when(store).create(eq(CrmTerritory.class), any(), any());
        assertThatThrownBy(() -> territories(false).create(admin, Map.of())).hasMessageContaining("isn't a member");
        doReturn(terr("1", 0, List.of("India"), "a@a.com")).when(store).create(eq(CrmTerritory.class), any(), any());
        assertThatThrownBy(() -> territories(true).create(admin, Map.of())).hasMessageContaining("Priority");
    }
    @Test void aLeadGoesToTheNextPersonInItsTerritoryAndTheTurnAdvances() {
        when(mongo.find(any(Query.class), eq(CrmTerritory.class))).thenReturn(List.of(terr("1", 10, List.of("India"), "a@a.com", "b@a.com"), terr("2", 999, List.of())));
        CrmTerritories t = territories(true);
        assertThat(t.nextOwner(admin, "india", "IT")).contains("a@a.com");
        verify(mongo).updateFirst(any(Query.class), any(Update.class), eq(CrmTerritory.class));
        assertThat(t.nextOwner(admin, "Brazil", "IT")).isEmpty();       // the catch-all has no owners, so it doesn't match
    }
    @Test void aFailureWhileAssigningNeverStopsLeadCreation() {
        when(mongo.find(any(Query.class), eq(CrmTerritory.class))).thenThrow(new RuntimeException("db down"));
        assertThat(territories(true).nextOwner(admin, "India", null)).isEmpty();
    }

    // ── partners ──
    @Test void partnersAreCheckedAndLinkedToTheirCompany() {
        CrmPartners p = new CrmPartners(store, audit);
        CrmPartner x = new CrmPartner(); x.setName("Acme Resellers"); x.setCommissionPct(new BigDecimal("120"));
        doReturn(x).when(store).create(eq(CrmPartner.class), any(), any());
        assertThatThrownBy(() -> p.create(manager, Map.of())).hasMessageContaining("0 to 100");
        x.setCommissionPct(new BigDecimal("10")); x.setType("MAGIC");
        assertThatThrownBy(() -> p.create(manager, Map.of())).hasMessageContaining("RESELLER");
        x.setType("RESELLER"); x.setContactEmail("not-an-email");
        assertThatThrownBy(() -> p.create(manager, Map.of())).hasMessageContaining("valid email");
        x.setContactEmail(" Sales@Acme.com "); x.setCompanyId("c1");
        when(store.loadForLink(eq(CrmCompany.class), any(), any(), eq("c1"), any())).thenReturn(new CrmCompany());
        assertThat(p.create(manager, Map.of()).getContactEmail()).isEqualTo("sales@acme.com");
        assertThatThrownBy(() -> p.create(support, Map.of())).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void aRepCanReadPartnersButNotChangeThem() {
        CrmPartners p = new CrmPartners(store, audit);
        assertThatThrownBy(() -> p.create(rep, Map.of())).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> p.update(rep, "x", Map.of())).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void performanceCountsDealsWonValueAndAnEstimatedCommissionPerCurrency() {
        CrmPartner pr = new CrmPartner(); pr.setCommissionPct(new BigDecimal("10"));
        when(store.load(eq(CrmPartner.class), any(), any(), any(), eq("pt"), any())).thenReturn(pr);
        CrmDeal w1 = deal("1", "WON", "c"); w1.setAmount(new BigDecimal("1500000")); w1.setCurrency("INR");
        CrmDeal w2 = deal("2", "WON", "c"); w2.setAmount(new BigDecimal("1000")); w2.setCurrency("USD");
        CrmDeal o = deal("3", "OPEN", "c"); o.setAmount(new BigDecimal("500")); o.setCurrency("INR"); CrmDeal l = deal("4", "LOST", "c");
        when(store.scan(eq(CrmDeal.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(w1, w2, o, l), false));
        Map<String, Object> r = new CrmPartners(store, audit).performance(manager, "pt");
        assertThat(r).containsEntry("won", 2L).containsEntry("open", 1L).containsEntry("lost", 1L);
        assertThat(((Map<String, BigDecimal>) r.get("estimatedCommission")).get("INR")).isEqualByComparingTo("150000");
        assertThat(((Map<String, BigDecimal>) r.get("estimatedCommission")).get("USD")).isEqualByComparingTo("100");
        assertThat((String) r.get("commissionNote")).contains("not an invoice");
        assertThatThrownBy(() -> new CrmPartners(store, audit).performance(support, "pt")).extracting("code").isEqualTo("FORBIDDEN");
    }

    // ── e-mail ──
    List<String[]> sent; boolean mailOk;
    private CrmMailer mailer(CrmCommercial commercial, CrmServiceDesk desk) {
        sent = new ArrayList<>(); mailOk = true;
        return new CrmMailer(store, audit, (to, name, subject, html) -> { sent.add(new String[]{to, subject, html}); return mailOk; }, commercial, desk);
    }
    private CrmQuote approvedQuote() {
        CrmQuote q = new CrmQuote(); q.setId("q1"); q.setNumber("Q-1"); q.setTitle("<script>x</script>"); q.setStatus("APPROVED"); q.setCurrency("INR"); q.setTotal(new BigDecimal("118")); q.setContactId("k1"); q.setTerms("Net 30 & more");
        CrmQuote.Line l = new CrmQuote.Line(); l.setDescription("Licence <b>"); l.setQuantity(BigDecimal.ONE); l.setUnitPrice(new BigDecimal("100")); l.setNetAmount(new BigDecimal("100")); q.getLines().add(l);
        when(store.load(eq(CrmQuote.class), any(), any(), any(), eq("q1"), any())).thenReturn(q);
        return q;
    }
    private void contact(String email, boolean unsub) { CrmContact c = new CrmContact(); c.setDisplayName("Priya Rao"); if (email != null) c.setEmails(new ArrayList<>(List.of(email))); c.setUnsubscribed(unsub); when(store.loadForLink(eq(CrmContact.class), any(), any(), eq("k1"), any())).thenReturn(c); }

    @Test void aQuoteIsEmailedEscapedAndOnlyThenMarkedSent() {
        CrmCommercial commercial = mock(CrmCommercial.class); CrmQuote q = approvedQuote(); contact("priya@abc.com", false);
        CrmQuote after = new CrmQuote(); after.setStatus("SENT"); when(commercial.markSent(any(), eq("q1"))).thenReturn(after);
        assertThat(mailer(commercial, mock(CrmServiceDesk.class)).sendQuote(manager, "q1", "Hi <Priya>").getStatus()).isEqualTo("SENT");
        assertThat(sent).hasSize(1); assertThat(sent.get(0)[0]).isEqualTo("priya@abc.com");
        assertThat(sent.get(0)[2]).doesNotContain("<script>").doesNotContain("Licence <b>").contains("&lt;script&gt;").contains("Hi &lt;Priya&gt;").contains("Net 30 &amp; more");
    }
    @Test void aFailedSendLeavesTheQuoteUntouchedAndSaysWhy() {
        CrmCommercial commercial = mock(CrmCommercial.class); approvedQuote(); contact("priya@abc.com", false);
        CrmMailer m = mailer(commercial, mock(CrmServiceDesk.class)); mailOk = false;
        assertThatThrownBy(() -> m.sendQuote(manager, "q1", null)).extracting("code").isEqualTo("MAIL_NOT_SENT");
        verify(commercial, never()).markSent(any(), any());
    }
    @Test void noContactNoAddressOrAnUnsubscribedContactStopsTheSend() {
        CrmCommercial commercial = mock(CrmCommercial.class); CrmQuote q = approvedQuote(); CrmMailer m = mailer(commercial, mock(CrmServiceDesk.class));
        q.setContactId(null);
        assertThatThrownBy(() -> m.sendQuote(manager, "q1", null)).hasMessageContaining("Pick a contact");
        q.setContactId("k1"); contact(null, false);
        assertThatThrownBy(() -> m.sendQuote(manager, "q1", null)).hasMessageContaining("no e-mail address");
        contact("p@abc.com", true);
        assertThatThrownBy(() -> m.sendQuote(manager, "q1", null)).extracting("code").isEqualTo("UNSUBSCRIBED");
        q.setStatus("DRAFT");
        assertThatThrownBy(() -> m.sendQuote(manager, "q1", null)).extracting("code").isEqualTo("NOT_APPROVED");
        assertThat(sent).isEmpty();
    }
    @Test void aTicketReplyIsLoggedOnlyIfTheMailWentOut() {
        CrmServiceDesk desk = mock(CrmServiceDesk.class);
        CrmTicket t = new CrmTicket(); t.setId("t1"); t.setNumber("T-1"); t.setSubject("Login fails"); t.setStatus("OPEN"); t.setContactId("k1");
        when(store.load(eq(CrmTicket.class), any(), any(), any(), eq("t1"), any())).thenReturn(t); contact("priya@abc.com", false);
        when(desk.comment(any(), eq("t1"), eq("Try again"), eq(false))).thenReturn(t);
        CrmMailer m = mailer(mock(CrmCommercial.class), desk);
        m.replyByEmail(support, "t1", " Try again ");
        assertThat(sent.get(0)[1]).isEqualTo("Re: [T-1] Login fails");
        verify(desk).comment(any(), eq("t1"), eq("Try again"), eq(false));
        mailOk = false;
        assertThatThrownBy(() -> m.replyByEmail(support, "t1", "Again")).extracting("code").isEqualTo("MAIL_NOT_SENT");
        verify(desk, times(1)).comment(any(), any(), any(), anyBoolean());
        assertThatThrownBy(() -> m.replyByEmail(support, "t1", "  ")).hasMessageContaining("Write the reply");
    }

    // ── acceptance links ──
    CrmFeature feature; CrmCommercial commercialMock;
    private CrmSignatures signatures() { feature = mock(CrmFeature.class); commercialMock = mock(CrmCommercial.class); return new CrmSignatures(store, audit, commercialMock, feature); }
    private CrmQuote sentQuote() { CrmQuote q = new CrmQuote(); q.setId("q1"); q.setNumber("Q-1"); q.setStatus("SENT"); q.setCurrency("INR"); q.setTotal(new BigDecimal("118")); q.setCompanyId("c1"); return q; }
    private CrmSignatureRequest requestFor(CrmQuote q, String token) { CrmSignatureRequest r = new CrmSignatureRequest(); r.setId("r1"); r.setOrganizationId("orgA"); r.setQuoteId("q1"); r.setTokenHash(SignatureRules.sha256(token)); r.setExpiresAt(Instant.now().plusSeconds(3600)); r.setDocumentHash(CrmSignatures.fingerprint(q)); return r; }

    @Test void aLinkCanOnlyBeMadeForASentQuoteAndTheTokenIsNeverStored() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote();
        when(store.load(eq(CrmQuote.class), any(), any(), any(), eq("q1"), any())).thenReturn(q);
        q.setStatus("DRAFT");
        assertThatThrownBy(() -> s.request(manager, "q1", null)).extracting("code").isEqualTo("NOT_SENT");
        q.setStatus("SENT");
        assertThatThrownBy(() -> s.request(manager, "q1", 400)).hasMessageContaining("1 to 60");
        Map<String, Object> out = s.request(manager, "q1", 7);
        String token = (String) out.get("token");
        ArgumentCaptor<CrmSignatureRequest> saved = ArgumentCaptor.forClass(CrmSignatureRequest.class);
        verify(mongo).insert(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isEqualTo(SignatureRules.sha256(token)).isNotEqualTo(token);
        assertThat(saved.getValue().toString()).doesNotContain(token);
        verify(mongo).updateMulti(any(Query.class), any(Update.class), eq(CrmSignatureRequest.class));      // earlier open links are cancelled
        assertThatThrownBy(() -> s.request(support, "q1", null)).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void anUnknownOrMalformedTokenLooksTheSameAndLeaksNothing() {
        CrmSignatures s = signatures();
        assertThatThrownBy(() -> s.view("short")).extracting("code").isEqualTo("LINK_INVALID");
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(null);
        assertThatThrownBy(() -> s.view(SignatureRules.newToken())).extracting("code").isEqualTo("LINK_INVALID");
    }
    @Test void theCustomerSeesOnlyWhatIsNeededToDecide() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote(); q.setOwnerEmail("secret-owner@a.com"); q.setNotes("internal note"); q.setApprovedBy("boss@a.com");
        CrmQuote.Line l = new CrmQuote.Line(); l.setDescription("Licence"); l.setQuantity(BigDecimal.ONE); l.setUnitPrice(new BigDecimal("100")); q.getLines().add(l);
        String token = SignatureRules.newToken();
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(requestFor(q, token));
        when(mongo.findOne(any(Query.class), eq(CrmQuote.class))).thenReturn(q);
        CrmCompany c = new CrmCompany(); c.setName("ABC Technologies"); when(mongo.findOne(any(Query.class), eq(CrmCompany.class))).thenReturn(c);
        Map<String, Object> v = s.view(token);
        assertThat(v).containsEntry("number", "Q-1").containsEntry("company", "ABC Technologies");
        assertThat(v.toString()).doesNotContain("secret-owner").doesNotContain("internal note").doesNotContain("boss@a.com").doesNotContain("c1");
    }
    @Test void aChangedExpiredOrUsedLinkIsRefusedWithAReason() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote(); String token = SignatureRules.newToken();
        CrmSignatureRequest r = requestFor(q, token);
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(r);
        when(mongo.findOne(any(Query.class), eq(CrmQuote.class))).thenReturn(q);
        q.setTotal(new BigDecimal("999"));                                   // someone edited it after the link was made
        assertThatThrownBy(() -> s.view(token)).extracting("code").isEqualTo("QUOTE_CHANGED");
        r.setExpiresAt(Instant.now().minusSeconds(1));
        assertThatThrownBy(() -> s.view(token)).extracting("code").isEqualTo("LINK_EXPIRED");
        r.setExpiresAt(Instant.now().plusSeconds(60)); r.setStatus("SIGNED");
        assertThatThrownBy(() -> s.view(token)).extracting("code").isEqualTo("ALREADY_DECIDED");
        r.setStatus("CANCELLED");
        assertThatThrownBy(() -> s.view(token)).extracting("code").isEqualTo("LINK_CANCELLED");
    }
    @Test void acceptingNeedsANameAndTickedBoxThenRecordsTheDecisionOnce() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote(); String token = SignatureRules.newToken();
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(requestFor(q, token));
        when(mongo.findOne(any(Query.class), eq(CrmQuote.class))).thenReturn(q);
        assertThatThrownBy(() -> s.accept(token, "A", true, "1.2.3.4", "UA")).hasMessageContaining("full name");
        assertThatThrownBy(() -> s.accept(token, "Priya Rao", false, "1.2.3.4", "UA")).hasMessageContaining("Tick the box");
        verifyNoInteractions(commercialMock);
        Map<String, Object> out = s.accept(token, "Priya Rao", true, "1.2.3.4", "UA");
        assertThat(out).containsEntry("accepted", true);
        ArgumentCaptor<CrmContext.Ctx> actor = ArgumentCaptor.forClass(CrmContext.Ctx.class);
        verify(commercialMock).decide(actor.capture(), eq("q1"), eq(true), isNull());
        assertThat(actor.getValue().email()).startsWith("customer-link:").doesNotContain("boss"); assertThat(actor.getValue().org()).isEqualTo("orgA");
        verify(audit).record(any(), eq("ACCEPT_BY_LINK"), eq("QUOTE"), eq("q1"), any(), any());
    }
    @Test void aSecondClickLosesTheRaceAndAFailedAcceptanceReopensTheLink() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote(); String token = SignatureRules.newToken();
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(requestFor(q, token));
        when(mongo.findOne(any(Query.class), eq(CrmQuote.class))).thenReturn(q);
        UpdateResult none = mock(UpdateResult.class); when(none.getModifiedCount()).thenReturn(0L);
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(CrmSignatureRequest.class))).thenReturn(none);
        assertThatThrownBy(() -> s.accept(token, "Priya Rao", true, "ip", "ua")).extracting("code").isEqualTo("ALREADY_DECIDED");
        verifyNoInteractions(commercialMock);
        UpdateResult one = mock(UpdateResult.class); when(one.getModifiedCount()).thenReturn(1L);
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(CrmSignatureRequest.class))).thenReturn(one);
        doThrow(CrmException.conflict("BAD_STATE", "no")).when(commercialMock).decide(any(), any(), anyBoolean(), any());
        assertThatThrownBy(() -> s.accept(token, "Priya Rao", true, "ip", "ua")).extracting("code").isEqualTo("BAD_STATE");
        ArgumentCaptor<Update> u = ArgumentCaptor.forClass(Update.class);
        verify(mongo, atLeast(2)).updateFirst(any(Query.class), u.capture(), eq(CrmSignatureRequest.class));
        assertThat(u.getValue().getUpdateObject().toString()).contains("PENDING");
    }
    @Test void decliningNeedsAReason() {
        CrmSignatures s = signatures(); CrmQuote q = sentQuote(); String token = SignatureRules.newToken();
        when(mongo.findOne(any(Query.class), eq(CrmSignatureRequest.class))).thenReturn(requestFor(q, token));
        when(mongo.findOne(any(Query.class), eq(CrmQuote.class))).thenReturn(q);
        assertThatThrownBy(() -> s.decline(token, "P", " ", "ip", "ua")).hasMessageContaining("why");
        assertThat(s.decline(token, "Priya", "Too expensive", "ip", "ua")).containsEntry("declined", true);
        verify(commercialMock).decide(any(), eq("q1"), eq(false), eq("Too expensive"));
    }

    // ── calendar and accounting ──
    @Test void theCalendarHoldsOnlyMyPlannedFollowUpsAndUpcomingContractEnds() {
        CrmActivity a = new CrmActivity(); a.setId("a1"); a.setType("FOLLOW_UP"); a.setSubject("Call Priya"); a.setDueAt(Instant.parse("2027-03-05T09:00:00Z"));
        when(mongo.find(any(Query.class), eq(CrmActivity.class))).thenReturn(List.of(a));
        CrmContract k = new CrmContract(); k.setId("k1"); k.setNumber("C-1"); k.setTitle("ABC support"); k.setEndDate(LocalDate.of(2027, 6, 30)); k.setNoticeDays(60);
        CrmContract past = new CrmContract(); past.setId("k2"); past.setNumber("C-0"); past.setEndDate(LocalDate.of(2020, 1, 1));
        when(store.scan(eq(CrmContract.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(k, past), false));
        String ics = new CrmCalendarAccounting(store, audit).calendar(manager, Instant.parse("2027-03-01T00:00:00Z"));
        assertThat(ics).contains("SUMMARY:follow up: Call Priya").contains("Contract ends: ABC support").doesNotContain("C-0");
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(q.capture(), eq(CrmActivity.class));
        assertThat(q.getValue().getQueryObject().toJson()).contains("mgr@a.com").contains("orgA").contains("PLANNED");
    }
    @Test void theAccountingFileHasOneRowPerLineOfAcceptedQuotesAndNeedsTheExportRight() {
        CrmCalendarAccounting acc = new CrmCalendarAccounting(store, audit);
        assertThatThrownBy(() -> acc.accountingCsv(rep)).extracting("code").isEqualTo("FORBIDDEN");
        CrmQuote q = new CrmQuote(); q.setNumber("Q-1"); q.setCurrency("INR"); q.setCompanyId("c1"); q.setTotal(new BigDecimal("236")); q.setDecidedAt(Instant.parse("2027-03-02T10:00:00Z"));
        for (String d : List.of("=Licence", "Support")) { CrmQuote.Line l = new CrmQuote.Line(); l.setDescription(d); l.setQuantity(BigDecimal.ONE); l.setUnitPrice(new BigDecimal("100")); l.setNetAmount(new BigDecimal("100")); l.setTaxAmount(new BigDecimal("18")); q.getLines().add(l); }
        when(store.scan(eq(CrmQuote.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(q), false));
        CrmCompany c = new CrmCompany(); c.setId("c1"); c.setName("ABC Technologies"); when(mongo.find(any(Query.class), eq(CrmCompany.class))).thenReturn(List.of(c));
        String csv = acc.accountingCsv(finance);
        assertThat(csv.split("\r\n")).hasSize(3);
        assertThat(csv).contains("Q-1,2027-03-02,ABC Technologies,INR,'=Licence").contains(",236");
        verify(audit).record(eq(finance), eq("EXPORT"), eq("ACCOUNTING"), eq("csv"), any(), any());
    }

    // ── Google Calendar through the existing Meeting Assistant connection ──
    com.prowosma.backend.uma.core.UmaCalendar gcal; com.prowosma.backend.uma.core.UmaGoogleAuth gauth;
    private CrmGoogleCalendar google() { gcal = mock(com.prowosma.backend.uma.core.UmaCalendar.class); gauth = mock(com.prowosma.backend.uma.core.UmaGoogleAuth.class); return new CrmGoogleCalendar(store, audit, gcal, gauth); }
    private CrmActivity planned(String id, String owner) { CrmActivity a = new CrmActivity(); a.setId(id); a.setOwnerEmail(owner); a.setStatus("PLANNED"); a.setType("FOLLOW_UP"); a.setSubject("Call Priya"); a.setDueAt(Instant.now().plusSeconds(3600)); return a; }
    private static com.prowosma.backend.uma.core.UmaCalendar.Event event() { return new com.prowosma.backend.uma.core.UmaCalendar.Event("g1", "x", null, null, null, "https://calendar.google.com/e", "confirmed", List.of(), null, null); }

    @Test void statusSaysWhatIsMissing() {
        CrmGoogleCalendar g = google();
        when(gauth.configured()).thenReturn(false);
        assertThat(g.status(manager)).containsEntry("ready", false); assertThat((String) g.status(manager).get("message")).contains("isn't set up");
        when(gauth.configured()).thenReturn(true); when(gauth.active("orgA", "mgr@a.com")).thenReturn(true); when(gauth.hasScope(eq("orgA"), eq("mgr@a.com"), anyString())).thenReturn(false);
        assertThat((String) g.status(manager).get("message")).contains("Calendar access");
        when(gauth.hasScope(eq("orgA"), eq("mgr@a.com"), anyString())).thenReturn(true);
        assertThat(g.status(manager)).containsEntry("ready", true).doesNotContainKey("message");
    }
    @Test void aFollowUpIsAddedToTheOwnersCalendarOnceAndRemembered() {
        CrmGoogleCalendar g = google(); CrmActivity a = planned("a1", "mgr@a.com");
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("a1"), any())).thenReturn(a);
        when(gcal.createPlainEvent(eq("orgA"), eq("mgr@a.com"), eq("follow up: Call Priya"), any(), any(), eq("Asia/Kolkata"), any())).thenReturn(event());
        assertThat(g.add(manager, "a1", "Asia/Kolkata")).containsEntry("added", true).containsEntry("link", "https://calendar.google.com/e");
        ArgumentCaptor<Update> u = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(any(Query.class), u.capture(), eq(CrmActivity.class));
        assertThat(u.getValue().getUpdateObject().toString()).contains("googleEventId").contains("g1");
        a.setGoogleEventId("g1");
        assertThatThrownBy(() -> g.add(manager, "a1", null)).extracting("code").isEqualTo("ALREADY_ON_CALENDAR");
    }
    @Test void onlyYourOwnPlannedFollowUpsGoToYourCalendar() {
        CrmGoogleCalendar g = google();
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("theirs"), any())).thenReturn(planned("theirs", "other@a.com"));
        assertThatThrownBy(() -> g.add(manager, "theirs", null)).extracting("code").isEqualTo("FORBIDDEN");
        CrmActivity done = planned("done", "mgr@a.com"); done.setStatus("COMPLETED");
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("done"), any())).thenReturn(done);
        assertThatThrownBy(() -> g.add(manager, "done", null)).extracting("code").isEqualTo("NOT_PLANNED");
        verifyNoInteractions(gcal);
        assertThat(CrmGoogleCalendar.eligible(planned("x", "A@a.com"), "a@a.com")).isTrue(); assertThat(CrmGoogleCalendar.eligible(done, "mgr@a.com")).isFalse();
    }
    @Test void aGoogleProblemIsShownWithItsHintAndNothingIsRemembered() {
        CrmGoogleCalendar g = google(); CrmActivity a = planned("a1", "mgr@a.com");
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("a1"), any())).thenReturn(a);
        when(gcal.createPlainEvent(any(), any(), any(), any(), any(), any(), any())).thenThrow(new com.prowosma.backend.uma.core.UmaException(org.springframework.http.HttpStatus.CONFLICT, "GOOGLE_NOT_CONNECTED", "Your Google account isn't connected.", "Connect it."));
        assertThatThrownBy(() -> g.add(manager, "a1", null)).extracting("code").isEqualTo("GOOGLE_NOT_CONNECTED");
        verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(CrmActivity.class));
    }
    @Test void addAllStopsAtTheFirstProblemAndTellsWhy() {
        CrmGoogleCalendar g = google();
        CrmActivity a1 = planned("a1", "mgr@a.com"), a2 = planned("a2", "mgr@a.com");
        when(mongo.find(any(Query.class), eq(CrmActivity.class))).thenReturn(List.of(a1, a2));
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("a1"), any())).thenReturn(a1);
        when(store.load(eq(CrmActivity.class), any(), any(), any(), eq("a2"), any())).thenReturn(a2);
        when(gcal.createPlainEvent(any(), any(), any(), any(), any(), any(), any())).thenReturn(event()).thenThrow(new com.prowosma.backend.uma.core.UmaException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_UNAVAILABLE", "Google Calendar is busy."));
        Map<String, Object> r = g.addAll(manager, null);
        assertThat(r).containsEntry("added", 1).containsEntry("stoppedBecause", "Google Calendar is busy.");
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(q.capture(), eq(CrmActivity.class));
        assertThat(q.getValue().getQueryObject().toString()).contains("mgr@a.com").contains("PLANNED").contains("googleEventId");
    }
}
