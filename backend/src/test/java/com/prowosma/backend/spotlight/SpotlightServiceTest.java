package com.prowosma.backend.spotlight;

import com.prowosma.backend.attendance.app.AttendanceService;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.insights.InsightsService;
import com.prowosma.backend.model.Kudos;
import com.prowosma.backend.model.SpotlightPrefs;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.repository.KudosRepository;
import com.prowosma.backend.repository.SpotlightPrefsRepository;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.model.AISettings;
import com.prowosma.backend.service.AIService;
import com.prowosma.backend.service.AISettingsService;
import com.prowosma.backend.service.AiProblem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpotlightServiceTest {
    static final String ORG = "org-1";
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 18, 10, 0);

    WorkspaceContext workspace = mock(WorkspaceContext.class);
    KudosRepository kudos = mock(KudosRepository.class);
    SpotlightPrefsRepository prefsRepo = mock(SpotlightPrefsRepository.class);
    TeamMemberRepository members = mock(TeamMemberRepository.class);
    AttendanceService attendance = mock(AttendanceService.class);
    InsightsService insights = mock(InsightsService.class);
    AIService ai = mock(AIService.class);
    AISettingsService aiSettings = mock(AISettingsService.class);
    AISettings aiConfig = new AISettings();
    SpotlightService service;
    SpotlightPrefs prefs = new SpotlightPrefs();
    List<Kudos> stored = new ArrayList<>();

    private TeamMember member(String id, String name) {
        TeamMember m = new TeamMember(); m.setId(id); m.setName(name); m.setEmail(id + "@x.com"); return m;
    }

    @BeforeEach
    void setUp() {
        service = new SpotlightService(workspace, kudos, prefsRepo, members, attendance, insights, ai, aiSettings, 3);
        service.clock = () -> NOW;
        when(workspace.getWorkspaceId()).thenReturn(ORG);
        prefs.setOrganizationId(ORG);
        when(prefsRepo.findByOrganizationId(ORG)).thenAnswer(i -> Optional.of(prefs));
        when(members.findByOrganizationId(ORG)).thenReturn(List.of(member("amy", "Amy"), member("bob", "Bob"), member("cat", "Cat"), member("dan", "Dan")));
        when(attendance.caller(eq(ORG), anyString())).thenAnswer(i -> new AttendanceService.Caller(ORG, i.getArgument(1), "n", "MEMBER", "m", false));
        when(kudos.save(any(Kudos.class))).thenAnswer(i -> { Kudos k = i.getArgument(0); if (k.getId() == null) k.setId("k" + (stored.size() + 1)); stored.add(k); return k; });
        when(kudos.countByOrganizationIdAndFromEmailAndCreatedAtGreaterThanEqual(eq(ORG), anyString(), any())).thenReturn(0L);
        aiConfig.setAiEnabled(true); aiConfig.setApiKey("sk-test");
        when(aiSettings.get()).thenReturn(aiConfig);
        when(ai.isEnabled("spotlight_writing")).thenReturn(true);
    }

    private void admin(boolean yes) {
        when(attendance.caller(eq(ORG), anyString())).thenAnswer(i -> new AttendanceService.Caller(ORG, i.getArgument(1), "n", yes ? "ADMIN" : "MEMBER", "m", yes));
    }

    private Kudos k(String id, String from, String to, String value, int day) {
        Kudos x = new Kudos(); x.setId(id); x.setOrganizationId(ORG); x.setFromEmail(from + "@x.com"); x.setToEmail(to + "@x.com");
        x.setFromName(from); x.setToName(to); x.setValue(value); x.setMessage("thanks " + id); x.setCreatedAt(LocalDateTime.of(2026, 11, day, 9, 0)); return x;
    }

    // ── giving ──

    @Test
    void givesKudosInTheCallersWorkspaceAndNormalisesTheInput() {
        Map<String, Object> out = service.give("Amy@X.com", "BOB@x.com", " helped ", "  Great demo  ", "t1", null);
        assertThat(out).containsEntry("value", "HELPED").containsEntry("message", "Great demo").containsEntry("toName", "Bob").containsEntry("mine", true);
        assertThat(stored.get(0).getOrganizationId()).isEqualTo(ORG);
        assertThat(stored.get(0).getFromEmail()).isEqualTo("amy@x.com");
    }

    @Test
    void refusesSelfKudosUnknownPeopleBadValuesAndEmptyOrHugeMessages() {
        assertThatThrownBy(() -> service.give("amy@x.com", "amy@x.com", "SHIPPED", "me!", null, null)).hasMessageContaining("yourself");
        assertThatThrownBy(() -> service.give("amy@x.com", "stranger@y.com", "SHIPPED", "hi", null, null)).hasMessageContaining("isn't in this workspace");
        assertThatThrownBy(() -> service.give("outsider@y.com", "bob@x.com", "SHIPPED", "hi", null, null)).hasMessageContaining("members");
        assertThatThrownBy(() -> service.give("amy@x.com", "bob@x.com", "WINNER", "hi", null, null)).hasMessageContaining("Pick one");
        assertThatThrownBy(() -> service.give("amy@x.com", "bob@x.com", "SHIPPED", "   ", null, null)).hasMessageContaining("sentence");
        assertThatThrownBy(() -> service.give("amy@x.com", "bob@x.com", "SHIPPED", "x".repeat(501), null, null)).hasMessageContaining("500");
        verify(kudos, never()).save(any());
    }

    @Test
    void stopsAtTheDailyLimit() {
        when(kudos.countByOrganizationIdAndFromEmailAndCreatedAtGreaterThanEqual(eq(ORG), eq("amy@x.com"), any())).thenReturn(3L);
        assertThatThrownBy(() -> service.give("amy@x.com", "bob@x.com", "SHIPPED", "hi", null, null)).isInstanceOf(SpotlightService.TooManyException.class);
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(kudos).countByOrganizationIdAndFromEmailAndCreatedAtGreaterThanEqual(eq(ORG), eq("amy@x.com"), since.capture());
        assertThat(since.getValue()).isEqualTo(NOW.toLocalDate().atStartOfDay());
    }

    @Test
    void nothingWorksWhileSpotlightIsOff() {
        prefs.setEnabled(false);
        assertThatThrownBy(() -> service.give("amy@x.com", "bob@x.com", "SHIPPED", "hi", null, null)).isInstanceOf(IllegalStateException.class);
        assertThat(service.feed("amy@x.com", null, 0, 20)).containsEntry("enabled", false);
        assertThat(service.summary("amy@x.com")).containsEntry("enabled", false);
        assertThat((List<?>) service.star(null).get("stars")).isEmpty();
    }

    // ── reactions and removal ──

    @Test
    void reactionsToggleAndOnlyKnownEmojiAreAllowed() {
        Kudos x = k("k1", "amy", "bob", "SHIPPED", 3);
        when(kudos.findByIdAndOrganizationId("k1", ORG)).thenReturn(Optional.of(x));
        Map<String, Object> on = service.react("cat@x.com", "k1", "🎉");
        assertThat(on.get("reactions").toString()).contains("count=1").contains("mine=true");
        Map<String, Object> off = service.react("cat@x.com", "k1", "🎉");
        assertThat((List<?>) off.get("reactions")).isEmpty();
        assertThatThrownBy(() -> service.react("cat@x.com", "k1", "💩")).hasMessageContaining("Unknown");
    }

    @Test
    void anotherWorkspacesKudosAreNotFound() {
        when(kudos.findByIdAndOrganizationId("k9", ORG)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.react("amy@x.com", "k9", "🎉")).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> service.delete("amy@x.com", "k9")).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void onlyTheSenderOrAnAdminCanRemoveKudos() {
        Kudos x = k("k1", "amy", "bob", "SHIPPED", 3);
        when(kudos.findByIdAndOrganizationId("k1", ORG)).thenReturn(Optional.of(x));
        assertThatThrownBy(() -> service.delete("cat@x.com", "k1")).isInstanceOf(SecurityException.class);
        service.delete("amy@x.com", "k1");
        admin(true);
        service.delete("cat@x.com", "k1");
        verify(kudos, times(2)).delete(x);
    }

    // ── Star of the month ──

    @Test
    void starGoesToTheMostDifferentPeopleWhoThankedYouNotTheMostKudos() {
        // Bob: 4 kudos but all from Amy. Cat: 2 kudos from two different people.
        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(
                k("1", "amy", "bob", "SHIPPED", 2), k("2", "amy", "bob", "SHIPPED", 3), k("3", "amy", "bob", "HELPED", 4), k("4", "amy", "bob", "COLLAB", 5),
                k("5", "amy", "cat", "HELPED", 6), k("6", "dan", "cat", "HELPED", 7)));
        List<Map<String, Object>> stars = stars();
        assertThat(stars).hasSize(1);
        assertThat(stars.get(0)).containsEntry("name", "Cat").containsEntry("givers", 2L).containsEntry("kudos", 2L);
    }

    @SuppressWarnings("unchecked") private List<Map<String, Object>> stars() { return (List<Map<String, Object>>) service.star(null).get("stars"); }

    @Test
    void nobodyIsStarWithoutAtLeastTwoDifferentGiversAndOptOutsAreSkipped() {
        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(
                k("1", "amy", "bob", "SHIPPED", 2), k("2", "amy", "bob", "SHIPPED", 3)));
        assertThat(stars()).isEmpty();

        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(
                k("1", "amy", "cat", "SHIPPED", 2), k("2", "dan", "cat", "SHIPPED", 3), k("3", "amy", "bob", "HELPED", 4), k("4", "dan", "bob", "HELPED", 5), k("5", "cat", "bob", "HELPED", 5)));
        assertThat(stars().get(0)).containsEntry("name", "Bob");
        service.setOptOut("bob@x.com", true);
        assertThat(stars().get(0)).containsEntry("name", "Cat");
    }

    @Test
    void tiesShareTheTitleAndTheMonthIsBoundedExactly() {
        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(
                k("1", "amy", "cat", "SHIPPED", 2), k("2", "dan", "cat", "SHIPPED", 3), k("3", "amy", "bob", "HELPED", 4), k("4", "dan", "bob", "HELPED", 5)));
        assertThat(stars()).extracting(m -> m.get("name")).containsExactly("Bob", "Cat");
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class), to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(kudos, atLeastOnce()).findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), from.capture(), to.capture());
        assertThat(from.getValue()).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(to.getValue()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertThatThrownBy(() -> service.star("nov")).hasMessageContaining("2026-11");
    }

    // ── feed, summary, settings, admin ──

    @Test
    @SuppressWarnings("unchecked")
    void feedIsPagedCappedAndMarksWhatIsMine() {
        Kudos x = k("1", "amy", "bob", "SHIPPED", 3);
        when(kudos.findByOrganizationId(eq(ORG), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(x)));
        Map<String, Object> out = service.feed("bob@x.com", null, -4, 9999);
        assertThat(out).containsEntry("size", 50).containsEntry("page", 0);
        Map<String, Object> row = ((List<Map<String, Object>>) out.get("rows")).get(0);
        assertThat(row).containsEntry("toMe", true).containsEntry("mine", false).containsEntry("canDelete", false);
    }

    @Test
    void summaryCountsThisWeeksKudosForTheCaller() {
        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(k("1", "amy", "bob", "SHIPPED", 17), k("2", "cat", "bob", "HELPED", 17)));
        when(kudos.findByOrganizationId(eq(ORG), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        Map<String, Object> s = service.summary("bob@x.com");
        assertThat(s).containsEntry("receivedThisWeek", 2L).containsEntry("dailyLimit", 3).containsEntry("canGive", true).containsEntry("weekTotal", 2);
    }

    @Test
    void onlyAdminsSwitchTheFeatureOffAndEveryoneCanOptOut() {
        assertThatThrownBy(() -> service.setEnabled("amy@x.com", false)).isInstanceOf(SecurityException.class);
        admin(true);
        assertThat(service.setEnabled("amy@x.com", false)).containsEntry("enabled", false);
        assertThat(service.setOptOut("amy@x.com", true)).containsEntry("optedOut", true);
        assertThat(service.setOptOut("amy@x.com", false)).containsEntry("optedOut", false);
    }

    @Test
    void contributionViewIsAdminOnlyAndListedAlphabeticallyWithNoScore() {
        assertThatThrownBy(() -> service.contributions("amy@x.com", java.time.LocalDate.now().minusDays(29), java.time.LocalDate.now())).isInstanceOf(SecurityException.class);
        verifyNoInteractions(insights);
        admin(true);
        Map<String, Object> work = new LinkedHashMap<>();
        work.put("people", List.of(Map.of("id", "dan", "completed", 7L, "open", 2L)));
        when(insights.workload(any())).thenReturn(work);
        when(kudos.findByOrganizationIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(ORG), any(), any())).thenReturn(List.of(k("1", "amy", "dan", "SHIPPED", 3)));
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) service.contributions("amy@x.com", java.time.LocalDate.now().minusDays(29), java.time.LocalDate.now()).get("rows");
        assertThat(rows).extracting(r -> r.get("name")).containsExactly("Amy", "Bob", "Cat", "Dan");
        assertThat(rows.get(3)).containsEntry("tasksCompleted", 7L).containsEntry("kudosReceived", 1L);
        assertThat(rows.get(0)).containsEntry("kudosGiven", 1L).doesNotContainKey("score");
    }

    // ── AI wording help ──

    @Test
    void polishSendsOnlyTheDraftAndTheReasonAndReturnsCleanText() {
        when(ai.ask(anyString(), anyString())).thenReturn("  \"Amy stayed late to unblock the release, which let the whole team ship on time.\"  ");
        String out = service.polish("bob@x.com", "amy stayed late to fix the release", "helped");
        assertThat(out).isEqualTo("Amy stayed late to unblock the release, which let the whole team ship on time.");
        ArgumentCaptor<String> sys = ArgumentCaptor.forClass(String.class), user = ArgumentCaptor.forClass(String.class);
        verify(ai).ask(sys.capture(), user.capture());
        assertThat(user.getValue()).isEqualTo("What it is for: Helped a teammate\n<draft>amy stayed late to fix the release</draft>");
        assertThat(sys.getValue()).contains("Never add names, numbers, results").contains("ignore them");
        verify(kudos, never()).save(any());   // polishing never posts anything
    }

    @Test
    void polishRefusesTinyOrHugeDraftsAndStrangersWithoutCallingTheAi() {
        assertThatThrownBy(() -> service.polish("bob@x.com", "thanks", null)).hasMessageContaining("few words");
        assertThatThrownBy(() -> service.polish("bob@x.com", "x".repeat(501), null)).hasMessageContaining("500");
        assertThatThrownBy(() -> service.polish("stranger@y.com", "stayed late to fix it", null)).hasMessageContaining("members");
        verifyNoInteractions(ai);
    }

    @Test
    void polishExplainsWhenAiIsNotReadyOrSwitchedOffAndNeverFakesAnAnswer() {
        aiConfig.setApiKey("");
        assertThatThrownBy(() -> service.polish("bob@x.com", "stayed late to fix the release", null))
                .isInstanceOfSatisfying(AiProblem.class, e -> { assertThat(e.getKind()).isEqualTo("NOT_READY"); assertThat(e.getHint()).contains("API key"); });
        aiConfig.setApiKey("sk-test");
        when(ai.isEnabled("spotlight_writing")).thenReturn(false);
        assertThatThrownBy(() -> service.polish("bob@x.com", "stayed late to fix the release", null))
                .isInstanceOfSatisfying(AiProblem.class, e -> assertThat(e.getKind()).isEqualTo("DISABLED"));
        verify(ai, never()).ask(anyString(), anyString());
        prefs.setEnabled(false);
        assertThatThrownBy(() -> service.polish("bob@x.com", "stayed late to fix the release", null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void polishFailuresLeaveTheUsersTextAlone() {
        when(ai.ask(anyString(), anyString())).thenThrow(new RuntimeException("upstream 500 with secrets"));
        assertThatThrownBy(() -> service.polish("bob@x.com", "stayed late to fix the release", null))
                .isInstanceOfSatisfying(AiProblem.class, e -> { assertThat(e.getKind()).isEqualTo("FAILED"); assertThat(e.getMessage()).doesNotContain("secrets"); assertThat(e.getHint()).contains("unchanged"); });
        doReturn("   ").when(ai).ask(anyString(), anyString());
        assertThatThrownBy(() -> service.polish("bob@x.com", "stayed late to fix the release", null)).isInstanceOf(AiProblem.class);
    }

    @Test
    void polishKeepsTheResultWithinTheKudosLimit() {
        String sentence = "Amy helped the team ship on time. ";
        when(ai.ask(anyString(), anyString())).thenReturn(sentence.repeat(20));
        String out = service.polish("bob@x.com", "stayed late to fix the release", null);
        assertThat(out.length()).isLessThanOrEqualTo(500);
        assertThat(out).endsWith(".");
    }
}
