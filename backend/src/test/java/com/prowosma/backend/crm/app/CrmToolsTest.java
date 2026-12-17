package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.result.UpdateResult;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.model.AISettings;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.service.AIService;
import com.prowosma.backend.service.AISettingsService;
import com.prowosma.backend.service.AiProblem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Rules of the data tools with the store mocked: refusals, wiring, and what is (and isn't) sent or written. Permission scoping itself is covered in CrmStoreTest. */
class CrmToolsTest {
    CrmStore store; MongoTemplate mongo; CrmAudit audit;
    final CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "boss@a.com", CrmRole.CRM_ADMIN);
    final CrmContext.Ctx manager = new CrmContext.Ctx("orgA", "mgr@a.com", CrmRole.SALES_MANAGER);
    final CrmContext.Ctx rep = new CrmContext.Ctx("orgA", "rep@a.com", CrmRole.SALES_REP);
    final CrmContext.Ctx support = new CrmContext.Ctx("orgA", "sup@a.com", CrmRole.SUPPORT_AGENT);

    @BeforeEach void setUp() { store = mock(CrmStore.class); mongo = mock(MongoTemplate.class); audit = mock(CrmAudit.class); when(store.mongo()).thenReturn(mongo); }

    // ── custom fields ──
    private CrmFieldDefs defs() {
        CrmFieldDefs d = new CrmFieldDefs(); d.setOrganizationId("orgA");
        CrmFieldDefs.Def tier = new CrmFieldDefs.Def(); tier.setKey("tier"); tier.setLabel("Tier"); tier.setType("SELECT"); tier.setRequired(true); tier.setOptions(List.of("Gold", "Silver"));
        d.getByKind().put("COMPANY", List.of(tier));
        return d;
    }
    @Test void customValuesAreCheckedAgainstTheWorkspaceDefinitions() {
        when(mongo.findOne(any(Query.class), eq(CrmFieldDefs.class))).thenReturn(defs());
        CrmCustomFields cf = new CrmCustomFields(store, audit);
        assertThatThrownBy(() -> cf.check(admin, "COMPANY", Map.of("tier", "Bronze"))).isInstanceOf(CrmException.class).hasMessageContaining("must be one of");
        assertThatThrownBy(() -> cf.check(admin, "COMPANY", Map.of())).hasMessageContaining("required");
        assertThatCode(() -> cf.check(admin, "COMPANY", Map.of("tier", "Gold"))).doesNotThrowAnyException();
        assertThatCode(() -> cf.check(admin, "DEAL", Map.of())).doesNotThrowAnyException();
        assertThatThrownBy(() -> cf.check(admin, "DEAL", Map.of("x", 1))).hasMessageContaining("isn't a custom field");
    }
    @Test void aWorkspaceWithNoDefinitionsAcceptsRecordsWithoutCustomValues() {
        when(mongo.findOne(any(Query.class), eq(CrmFieldDefs.class))).thenReturn(null);
        assertThatCode(() -> new CrmCustomFields(store, audit).check(rep, "LEAD", Map.of())).doesNotThrowAnyException();
    }
    @Test void onlyAnAdminDefinesFieldsAndBadDefinitionsAreRefused() {
        CrmCustomFields cf = new CrmCustomFields(store, audit);
        assertThatThrownBy(() -> cf.save(rep, "COMPANY", List.of())).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> cf.save(admin, "PROJECT", List.of())).hasMessageContaining("companies, contacts, leads and deals");
        assertThatThrownBy(() -> cf.save(admin, "LEAD", List.of(Map.of("key", "Bad Key", "label", "x", "type", "TEXT")))).hasMessageContaining("valid field key");
        when(mongo.findOne(any(Query.class), eq(CrmFieldDefs.class))).thenReturn(null);
        var saved = cf.save(admin, "LEAD", List.of(Map.of("key", "budget", "label", "Budget", "type", "NUMBER", "required", false)));
        assertThat(saved).hasSize(1);
        verify(mongo).save(any(CrmFieldDefs.class));
    }

    // ── import / export ──
    CrmParties parties; CrmLeads leads; CrmImportExport io;
    private void io() { parties = mock(CrmParties.class); leads = mock(CrmLeads.class); io = new CrmImportExport(store, audit, parties, leads); }

    @Test void importNeedsTheImportRightForThatKind() {
        io();
        assertThatThrownBy(() -> io.preview(rep, "leads", "firstName,email\nA,a@x.com")).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> io.preview(support, "companies", "name\nA")).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> io.preview(admin, "deals", "name\nA")).hasMessageContaining("companies, contacts and leads");
    }
    @Test void previewExplainsMappingAndRefusalsAndWritesNothing() {
        io();
        Map<String, Object> p = io.preview(admin, "contacts", "First Name,Surname,Email,Mood\nPriya,Rao,priya@abc.com,happy\nRaj,,not-an-email,sad\n,,,\n");
        assertThat(p).containsEntry("rows", 3).containsEntry("ready", 1).containsEntry("refused", 2);
        assertThat((List<String>) p.get("ignoredColumns")).containsExactly("Mood");
        assertThat((List<?>) p.get("problems")).hasSize(2);
        verifyNoInteractions(parties, leads);
    }
    @Test void fileProblemsAreSaidInPlainWords() {
        io();
        assertThatThrownBy(() -> io.preview(admin, "companies", "name")).hasMessageContaining("header row and at least one row");
        assertThatThrownBy(() -> io.preview(admin, "companies", "colour,shape\nred,round")).hasMessageContaining("None of the column headings");
        assertThatThrownBy(() -> io.preview(admin, "companies", "name\n\"open")).hasMessageContaining("never closed");
        assertThatThrownBy(() -> io.preview(admin, "companies", "name\n" + "x\n".repeat(CrmImportExport.IMPORT_LIMIT + 1))).hasMessageContaining("Import up to");
    }
    @Test void commitSkipsDuplicatesKeepsGoingAfterABadRowAndAuditsOnce() {
        io();
        when(parties.createCompany(any(), any(), eq(false)))
                .thenReturn(new CrmCompany())
                .thenThrow(CrmException.conflict("POSSIBLE_DUPLICATE", "exists"))
                .thenThrow(CrmException.invalid("Currency bad"))
                .thenReturn(new CrmCompany());
        Map<String, Object> r = io.commit(admin, "companies", "name,industry\nA,x\nB,x\nC,x\nD,x\n,x\n");
        assertThat(r).containsEntry("created", 2).containsEntry("skipped", 1).containsEntry("failed", 2);
        verify(audit, times(1)).record(eq(admin), eq("IMPORT"), eq("COMPANIES"), eq("csv"), any(), any());
        verify(parties, times(4)).createCompany(any(), any(), eq(false));
    }
    @Test void exportNeedsTheExportRightAndNeutralisesFormulas() {
        io();
        assertThatThrownBy(() -> io.export(support, "companies")).extracting("code").isEqualTo("FORBIDDEN");
        CrmCompany c = new CrmCompany(); c.setName("=cmd|' /C calc'!A0"); c.setIndustry("IT, Services");
        when(store.scan(eq(CrmCompany.class), any(), eq(CrmObject.COMPANY), any(), eq(CrmImportExport.EXPORT_LIMIT))).thenReturn(new CrmStore.Scan<>(List.of(c), false));
        when(store.facts(any())).thenReturn(Map.of("name", c.getName(), "industry", c.getIndustry(), "tags", List.of("a", "b")));
        CrmImportExport.Export e = io.export(manager, "companies");
        assertThat(e.rows()).isEqualTo(1);
        assertThat(e.csv()).contains("'=cmd|' /C calc'!A0").contains("\"IT, Services\"").contains("a; b").doesNotContain(",=cmd").startsWith("name,type");
        verify(audit).record(eq(manager), eq("EXPORT"), eq("COMPANIES"), eq("csv"), any(), any());
    }

    // ── merge ──
    private static CrmCompany company(String id, String name) { CrmCompany c = new CrmCompany(); c.setId(id); c.setName(name); c.setOrganizationId("orgA"); return c; }
    private CrmMerge merge() {
        UpdateResult ur = mock(UpdateResult.class); when(ur.getModifiedCount()).thenReturn(2L);
        when(mongo.updateMulti(any(Query.class), any(), any(Class.class))).thenReturn(ur);
        when(mongo.find(any(Query.class), any(Class.class))).thenReturn(List.of());
        return new CrmMerge(store, audit);
    }
    @Test void mergingNeedsFullAccessNotJustOwnRecords() {
        CrmMerge m = merge();
        assertThatThrownBy(() -> m.mergeCompanies(rep, "a", "b")).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> m.duplicates(support, "companies")).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> m.mergeCompanies(admin, "a", "a")).hasMessageContaining("two different");
        assertThatThrownBy(() -> m.duplicates(admin, "deals")).hasMessageContaining("companies, contacts and leads");
    }
    @Test void aMergeMovesRecordsFillsGapsArchivesTheDuplicateAndLeavesAnAuditTrail() {
        CrmMerge m = merge();
        CrmCompany s = company("s", "ABC Technologies"), d = company("d", "ABC Tech");
        d.setIndustry("Software"); d.setType("CUSTOMER"); d.setDomains(new ArrayList<>(List.of("abc.com"))); d.setTags(new ArrayList<>(List.of("vip")));
        when(store.load(eq(CrmCompany.class), any(), eq(CrmObject.COMPANY), eq(CrmAction.UPDATE), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmCompany.class), any(), eq(CrmObject.COMPANY), eq(CrmAction.UPDATE), eq("d"), any())).thenReturn(d);
        Map<String, Object> r = m.mergeCompanies(admin, "s", "d");
        assertThat(r).containsEntry("merged", true).containsEntry("survivorId", "s");
        assertThat(s.getIndustry()).isEqualTo("Software");
        assertThat(s.getType()).isEqualTo("CUSTOMER");
        assertThat(s.getDomains()).contains("abc.com"); assertThat(s.getTags()).contains("vip");
        assertThat(d.isArchived()).isTrue(); assertThat(d.getMergedInto()).isEqualTo("s");
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo, atLeastOnce()).updateMulti(q.capture(), any(), any(Class.class));
        assertThat(q.getAllValues()).allSatisfy(x -> assertThat(x.getQueryObject().toJson()).contains("orgA"));   // every move is scoped to the workspace
        verify(store, times(2)).save(any(CrmCompany.class), eq(admin), isNull());
        verify(audit).record(eq(admin), eq("MERGE"), eq("COMPANY"), eq("s"), any(), any());
    }
    @Test void mergingTwiceIsHarmlessAndMergedRecordsCannotBeReused() {
        CrmMerge m = merge();
        CrmCompany s = company("s", "A"), d = company("d", "A"); d.setMergedInto("s");
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        assertThat(m.mergeCompanies(admin, "s", "d")).containsEntry("alreadyMerged", true);
        verify(store, never()).save(any(), any(), any());
        CrmCompany other = company("o", "B"), merged = company("s", "A"); merged.setMergedInto("z");
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("o"), any())).thenReturn(other);
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("m"), any())).thenReturn(merged);
        assertThatThrownBy(() -> m.mergeCompanies(admin, "m", "o")).extracting("code").isEqualTo("SURVIVOR_MERGED");
    }
    @Test void aParentAndItsChildCannotBeMergedBlindly() {
        CrmMerge m = merge();
        CrmCompany s = company("s", "Parent"), d = company("d", "Child"); d.setParentCompanyId("s");
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmCompany.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        assertThatThrownBy(() -> m.mergeCompanies(admin, "s", "d")).extracting("code").isEqualTo("PARENT_CHILD");
    }
    @Test void contactsKeepAllEmailsAndPhonesButNotTheDuplicatesConsent() {
        CrmMerge m = merge();
        CrmContact s = new CrmContact(), d = new CrmContact();
        s.setId("s"); s.setEmails(new ArrayList<>(List.of("a@x.com"))); s.setMarketingConsent(false);
        d.setId("d"); d.setEmails(new ArrayList<>(List.of("a@x.com", "b@x.com"))); d.setPhoneKeys(new ArrayList<>(List.of("9876543210"))); d.setMarketingConsent(true); d.setJobTitle("CTO");
        when(store.load(eq(CrmContact.class), any(), any(), any(), eq("s"), any())).thenReturn(s);
        when(store.load(eq(CrmContact.class), any(), any(), any(), eq("d"), any())).thenReturn(d);
        m.mergeContacts(admin, "s", "d");
        assertThat(s.getEmails()).containsExactly("a@x.com", "b@x.com");
        assertThat(s.getPhoneKeys()).containsExactly("9876543210");
        assertThat(s.getJobTitle()).isEqualTo("CTO");
        assertThat(s.isMarketingConsent()).isFalse();
        assertThat(d.getMergedInto()).isEqualTo("s");
    }
    @Test void duplicateGroupsComeFromSharedNamesDomainsEmailsAndPhones() {
        CrmMerge m = merge();
        CrmCompany a = company("1", "ABC Technologies"); a.setNameKey("abctech"); a.setDomains(List.of("abc.com"));
        CrmCompany b = company("2", "ABC Tech Pvt"); b.setNameKey("abctechpvt"); b.setDomains(List.of("abc.com"));
        CrmCompany c = company("3", "Other"); c.setNameKey("other"); c.setDomains(List.of("gmail.com"));
        CrmCompany e = company("4", "Another"); e.setNameKey("another"); e.setDomains(List.of("gmail.com"));
        when(store.scan(eq(CrmCompany.class), any(), any(), any(), anyInt())).thenReturn(new CrmStore.Scan<>(List.of(a, b, c, e), false));
        var groups = m.duplicates(admin, "companies");
        assertThat(groups).hasSize(1);       // shared free-mail domain isn't evidence
        assertThat(groups.get(0)).extracting(x -> x.get("id")).containsExactlyInAnyOrder("1", "2");
    }

    // ── targets ──
    TeamMemberRepository members;
    private CrmQuotas quotas() { members = mock(TeamMemberRepository.class); when(members.findAllByEmailAndOrganizationId(anyString(), anyString())).thenReturn(List.of()); return new CrmQuotas(store, audit, members); }

    @Test void targetsAreCheckedAndOnlyManagersSetThem() {
        CrmQuotas q = quotas();
        assertThatThrownBy(() -> q.set(rep, Map.of())).extracting("code").isEqualTo("FORBIDDEN");
        doReturn(quota("March", "team", "100")).when(store).create(eq(CrmQuota.class), any(), any());
        assertThatThrownBy(() -> q.set(manager, Map.of())).hasMessageContaining("2027-03");
        doReturn(quota("2027-03", "ghost@a.com", "100")).when(store).create(eq(CrmQuota.class), any(), any());
        assertThatThrownBy(() -> q.set(manager, Map.of())).hasMessageContaining("isn't a member");
        doReturn(quota("2027-03", "team", "0")).when(store).create(eq(CrmQuota.class), any(), any());
        assertThatThrownBy(() -> q.set(manager, Map.of())).hasMessageContaining("more than zero");
    }
    @Test void settingTheSameTargetAgainReplacesItInsteadOfStackingAnother() {
        CrmQuotas q = quotas();
        doReturn(quota("2027-03", "team", "500")).when(store).create(eq(CrmQuota.class), any(), any());
        CrmQuota existing = quota("2027-03", "team", "100"); existing.setId("q1");
        when(mongo.findOne(any(Query.class), eq(CrmQuota.class))).thenReturn(existing);
        when(store.save(any(CrmQuota.class), any(), any())).thenAnswer(i -> i.getArgument(0));
        CrmQuota saved = q.set(manager, Map.of());
        assertThat(saved.getId()).isEqualTo("q1"); assertThat(saved.getTarget()).isEqualByComparingTo("500");
        verify(store, never()).insert(any(), any(), any());
    }
    private static CrmQuota quota(String period, String subject, String target) { CrmQuota q = new CrmQuota(); q.setPeriod(period); q.setSubject(subject); q.setTarget(new BigDecimal(target)); return q; }
    private static CrmDeal won(String owner, String amount, String cur, LocalDate closed) { CrmDeal d = new CrmDeal(); d.setId(UUID.randomUUID().toString()); d.setOwnerEmail(owner); d.setAmount(new BigDecimal(amount)); d.setCurrency(cur); d.setActualCloseDate(closed); d.setStatus("WON"); return d; }

    @Test void attainmentCountsOnlyWonDealsInThePeriodAndCurrencyAndSaysWhatItLeftOut() {
        CrmQuotas q = quotas();
        CrmQuota team = quota("2027-03", "team", "2000000"); team.setCurrency("INR");
        CrmQuota priya = quota("2027-03", "priya@a.com", "1000000"); priya.setCurrency("INR");
        when(mongo.find(any(Query.class), eq(CrmQuota.class))).thenReturn(List.of(team, priya));
        List<CrmDeal> deals = List.of(
                won("priya@a.com", "1500000", "INR", LocalDate.of(2027, 3, 10)),
                won("raj@a.com", "250000", "INR", LocalDate.of(2027, 3, 31)),
                won("priya@a.com", "900000", "INR", LocalDate.of(2027, 4, 1)),    // next month
                won("priya@a.com", "5000", "USD", LocalDate.of(2027, 3, 5)));     // other currency
        when(store.scan(eq(CrmDeal.class), any(), eq(CrmObject.DEAL), any(), anyInt())).thenReturn(new CrmStore.Scan<>(deals, false));
        Map<String, Object> r = q.attainment(manager, "2027-03", LocalDate.of(2027, 3, 16));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) r.get("rows");
        Map<String, Object> t = rows.stream().filter(x -> "team".equals(x.get("subject"))).findFirst().orElseThrow(), p = rows.stream().filter(x -> "priya@a.com".equals(x.get("subject"))).findFirst().orElseThrow();
        assertThat((BigDecimal) t.get("won")).isEqualByComparingTo("1750000"); assertThat((BigDecimal) t.get("attainmentPct")).isEqualByComparingTo("87.5");
        assertThat((BigDecimal) p.get("won")).isEqualByComparingTo("1500000"); assertThat((BigDecimal) p.get("attainmentPct")).isEqualByComparingTo("150.0");
        assertThat(r).containsEntry("wonDealsNotInAnyTarget", 1L).containsEntry("partial", false);
        assertThat((int) r.get("elapsedPct")).isBetween(45, 55);
    }
    @Test void supportAgentsCannotSeeTargets() {
        assertThatThrownBy(() -> quotas().attainment(support, "2027-03", LocalDate.now())).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> quotas().attainment(manager, "soon", LocalDate.now())).hasMessageContaining("2027-03");
    }

    // ── AI assistant ──
    AIService ai; AISettingsService settings; CrmAssistant assistant;
    private void assistant(boolean on, boolean featureOn) {
        ai = mock(AIService.class); settings = mock(AISettingsService.class);
        AISettings s = new AISettings(); s.setAiEnabled(on); s.setApiKey(on ? "k" : null);
        when(settings.get()).thenReturn(s); when(ai.isEnabled("crm_assistant")).thenReturn(featureOn);
        assistant = new CrmAssistant(store, audit, ai, settings);
    }
    private CrmLead lead() { CrmLead l = new CrmLead(); l.setId("l1"); l.setDisplayName("Priya Rao"); l.setCompanyName("ABC Technologies"); l.setEmail("priya@abc.com"); l.setPhone("+91 98765 43210"); l.setSource("WEBSITE"); return l; }

    @Test void theAssistantSaysWhyItCannotHelpAndTouchesNothing() {
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("l1"), any())).thenReturn(lead());
        assistant(false, true);
        assertThatThrownBy(() -> assistant.leadEmail(rep, "l1", null)).isInstanceOf(AiProblem.class).extracting("kind").isEqualTo("NOT_READY");
        assistant(true, false);
        assertThatThrownBy(() -> assistant.leadEmail(rep, "l1", null)).isInstanceOf(AiProblem.class).extracting("kind").isEqualTo("DISABLED");
        verify(ai, never()).ask(any(), any()); verifyNoInteractions(audit);
    }
    @Test void aDraftIsLabelledNeverSentAndNeverContainsContactDetails() {
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("l1"), any())).thenReturn(lead());
        assistant(true, true);
        when(ai.ask(any(), any())).thenReturn("Subject: Hello\n\nHi Priya...");
        Map<String, Object> r = assistant.leadEmail(rep, "l1", "book a demo");
        assertThat(r).containsEntry("aiGenerated", true).containsEntry("text", "Subject: Hello\n\nHi Priya...");
        assertThat((String) r.get("label")).contains("AI-generated");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).ask(any(), prompt.capture());
        assertThat(prompt.getValue()).contains("Priya Rao").contains("ABC Technologies").contains("book a demo").doesNotContain("priya@abc.com").doesNotContain("98765");
        verify(audit).record(eq(rep), eq("AI_ASSIST"), eq("LEAD"), eq("l1"), eq(Map.of()), any());
    }
    @Test void aProviderFailureBecomesAFriendlyProblemAndLongGoalsAreRefused() {
        when(store.load(eq(CrmLead.class), any(), any(), any(), eq("l1"), any())).thenReturn(lead());
        assistant(true, true);
        when(ai.ask(any(), any())).thenThrow(new RuntimeException("boom: sk-secret"));
        assertThatThrownBy(() -> assistant.leadEmail(rep, "l1", null)).isInstanceOf(AiProblem.class).hasMessageNotContaining("sk-secret").extracting("kind").isEqualTo("FAILED");
        assertThatThrownBy(() -> assistant.leadEmail(rep, "l1", "x".repeat(301))).hasMessageContaining("300");
    }
    @Test void aDealBriefUsesDealFactsOnly() {
        CrmDeal d = new CrmDeal(); d.setId("d1"); d.setName("ABC rollout"); d.setStatus("OPEN"); d.setAmount(new BigDecimal("1500000")); d.setCurrency("INR"); d.setProbability(40); d.setNextStep("Send proposal");
        when(store.load(eq(CrmDeal.class), any(), eq(CrmObject.DEAL), any(), eq("d1"), any())).thenReturn(d);
        when(mongo.find(any(Query.class), eq(CrmActivity.class))).thenReturn(List.of());
        assistant(true, true);
        when(ai.ask(any(), any())).thenReturn("Brief...");
        assertThat(assistant.dealBrief(manager, "d1")).containsEntry("aiGenerated", true);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).ask(any(), prompt.capture());
        assertThat(prompt.getValue()).contains("ABC rollout").contains("1500000 INR").contains("Send proposal").contains("<data>");
    }

    // ── webhooks ──
    CrmWebhooks hooks; List<String[]> sent; int answer;
    private void hooks(boolean publicHost) {
        sent = new ArrayList<>(); answer = 200;
        hooks = new CrmWebhooks(store, audit, new ObjectMapper(), (url, headers, body) -> { sent.add(new String[]{url, headers.get("X-Prowosma-Signature"), headers.get("X-Prowosma-Timestamp"), body}); return answer; }, Runnable::run, h -> publicHost);
    }
    private CrmWebhook hook() { CrmWebhook w = new CrmWebhook(); w.setId("w1"); w.setOrganizationId("orgA"); w.setName("Zapier"); w.setUrl("https://hooks.example.com/x"); w.setSecret("whsec_abc"); w.setEvents(List.of("LEAD_CREATED")); return w; }

    @Test void theSecretIsShownOnceAndNeverListed() {
        hooks(true);
        doReturn(hook()).when(store).create(eq(CrmWebhook.class), any(), any());
        when(store.insert(any(CrmWebhook.class), any(), any())).thenAnswer(i -> { CrmWebhook w = i.getArgument(0); w.setId("w1"); return w; });
        when(mongo.count(any(Query.class), eq(CrmWebhook.class))).thenReturn(0L);
        Map<String, Object> created = hooks.create(admin, Map.of());
        assertThat((String) created.get("secret")).startsWith("whsec_").hasSizeGreaterThan(30);
        when(mongo.find(any(Query.class), eq(CrmWebhook.class))).thenReturn(List.of(hook()));
        assertThat(hooks.list(admin).toString()).doesNotContain("whsec_");
        ArgumentCaptor<Map<String, Object>> changes = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq(admin), eq("CREATE"), eq("WEBHOOK"), eq("w1"), changes.capture(), any());
        assertThat(changes.getValue().toString()).doesNotContain("whsec_");
    }
    @Test void hooksAreAdminOnlyAndAddressesAreChecked() {
        hooks(true);
        assertThatThrownBy(() -> hooks.list(rep)).extracting("code").isEqualTo("FORBIDDEN");
        CrmWebhook bad = hook(); bad.setUrl("http://localhost/x");
        doReturn(bad).when(store).create(eq(CrmWebhook.class), any(), any());
        assertThatThrownBy(() -> hooks.create(admin, Map.of())).hasMessageContaining("https");
        CrmWebhook ev = hook(); ev.setEvents(List.of("EVERYTHING"));
        doReturn(ev).when(store).create(eq(CrmWebhook.class), any(), any());
        assertThatThrownBy(() -> hooks.create(admin, Map.of())).hasMessageContaining("isn't an event");
    }
    @Test void anEventIsSignedSentOnlyToSubscribersAndCarriesNoContactDetails() {
        hooks(true);
        when(mongo.find(any(Query.class), eq(CrmWebhook.class))).thenReturn(List.of(hook()));
        hooks.dispatch(admin, "LEAD_CREATED", "LEAD", "l1", Map.of("displayName", "Priya Rao", "email", "priya@abc.com", "phone", "98765", "status", "NEW"));
        assertThat(sent).hasSize(1);
        String[] s = sent.get(0);
        assertThat(s[3]).contains("\"event\":\"LEAD_CREATED\"").contains("\"recordId\":\"l1\"").contains("Priya Rao").doesNotContain("priya@abc.com").doesNotContain("98765").doesNotContain("whsec_");
        assertThat(s[1]).isEqualTo("sha256=" + WebhookSigner.sign("whsec_abc", Long.parseLong(s[2]), s[3]));
        verify(mongo).insert(argThat((CrmWebhookDelivery d) -> "DELIVERED".equals(d.getStatus()) && d.getHttpStatus() == 200));
    }
    @Test void aPrivateTargetIsBlockedAndAFailingReceiverIsSwitchedOffAfterRepeatedFailures() {
        hooks(false);
        CrmWebhookDelivery blocked = hooks.deliver("orgA", hook(), "LEAD_CREATED", "LEAD", "l1", Map.of());
        assertThat(blocked.getStatus()).isEqualTo("BLOCKED"); assertThat(sent).isEmpty();
        hooks(true); answer = 500;
        CrmWebhook h = hook(); h.setConsecutiveFailures(CrmWebhooks.DISABLE_AFTER - 1);
        CrmWebhookDelivery failed = hooks.deliver("orgA", h, "LEAD_CREATED", "LEAD", "l1", Map.of());
        assertThat(failed.getStatus()).isEqualTo("FAILED"); assertThat(failed.getMessage()).contains("500");
        ArgumentCaptor<org.springframework.data.mongodb.core.query.Update> u = ArgumentCaptor.forClass(org.springframework.data.mongodb.core.query.Update.class);
        verify(mongo, times(2)).updateFirst(any(Query.class), u.capture(), eq(CrmWebhook.class));
        assertThat(((org.bson.Document) u.getValue().getUpdateObject().get("$set")).get("enabled")).isEqualTo(false);
    }
    @Test void aSenderThatThrowsNeverEscapesDispatch() {
        sent = new ArrayList<>();
        hooks = new CrmWebhooks(store, audit, new ObjectMapper(), (url, headers, body) -> { throw new java.io.IOException("down"); }, Runnable::run, h -> true);
        when(mongo.find(any(Query.class), eq(CrmWebhook.class))).thenReturn(List.of(hook()));
        assertThatCode(() -> hooks.dispatch(admin, "LEAD_CREATED", "LEAD", "l1", Map.of())).doesNotThrowAnyException();
        verify(mongo).insert(argThat((CrmWebhookDelivery d) -> "FAILED".equals(d.getStatus()) && !d.getMessage().contains("down")));
    }
    @Test void noSubscribersMeansNothingHappens() {
        hooks(true);
        when(mongo.find(any(Query.class), eq(CrmWebhook.class))).thenReturn(List.of());
        hooks.dispatch(admin, "DEAL_CREATED", "DEAL", "d1", Map.of());
        assertThat(sent).isEmpty();
    }
}
