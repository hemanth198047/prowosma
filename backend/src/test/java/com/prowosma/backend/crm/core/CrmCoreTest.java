package com.prowosma.backend.crm.core;

import com.prowosma.backend.crm.core.LeadScoring.*;
import com.prowosma.backend.crm.core.StageRules.StageDef;
import com.prowosma.backend.crm.core.StageRules.Type;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CrmCoreTest {
    // ── permissions ──
    @Test void adminCanDoEverythingEverywhere() {
        for (CrmObject o : CrmObject.values()) for (CrmAction a : CrmAction.values()) assertThat(CrmRole.CRM_ADMIN.can(o, a)).as(o + " " + a).isTrue();
    }

    @Test void repReadsAllCompaniesButChangesOnlyOwn_andSeesOnlyOwnDeals() {
        assertThat(CrmRole.SALES_REP.scope(CrmObject.COMPANY, CrmAction.READ)).isEqualTo(CrmScope.ALL);
        assertThat(CrmRole.SALES_REP.scope(CrmObject.COMPANY, CrmAction.UPDATE)).isEqualTo(CrmScope.OWN);
        assertThat(CrmRole.SALES_REP.scope(CrmObject.DEAL, CrmAction.READ)).isEqualTo(CrmScope.OWN);
        assertThat(CrmRole.SALES_REP.scope(CrmObject.DEAL, CrmAction.DELETE)).isEqualTo(CrmScope.NONE);
    }

    @Test void repCannotConfigureExportOrSeeSensitive() {
        for (CrmAction a : List.of(CrmAction.CONFIGURE, CrmAction.EXPORT, CrmAction.VIEW_SENSITIVE, CrmAction.APPROVE, CrmAction.ASSIGN))
            for (CrmObject o : CrmObject.values()) assertThat(CrmRole.SALES_REP.can(o, a)).as(o + " " + a).isFalse();
    }

    @Test void readOnlyNeverWrites() {
        for (CrmObject o : CrmObject.values()) for (CrmAction a : CrmAction.values()) if (a != CrmAction.READ) assertThat(CrmRole.READ_ONLY.can(o, a)).isFalse();
        assertThat(CrmRole.READ_ONLY.can(CrmObject.LEAD, CrmAction.READ)).isFalse();
    }

    @Test void supportAgentWorksTicketsButCannotEditDeals() {
        assertThat(CrmRole.SUPPORT_AGENT.can(CrmObject.TICKET, CrmAction.UPDATE)).isTrue();
        assertThat(CrmRole.SUPPORT_AGENT.can(CrmObject.DEAL, CrmAction.READ)).isFalse();
    }

    @Test void onlyFinanceAndManagersSeeSensitiveAndApprove() {
        assertThat(CrmRole.FINANCE.can(CrmObject.QUOTE, CrmAction.VIEW_SENSITIVE)).isTrue();
        assertThat(CrmRole.SALES_MANAGER.can(CrmObject.DEAL, CrmAction.APPROVE)).isTrue();
        assertThat(CrmRole.MARKETING.can(CrmObject.DEAL, CrmAction.VIEW_SENSITIVE)).isFalse();
    }

    @Test void parsesRoleNamesWithFallback() {
        assertThat(CrmRole.parse("sales_manager", CrmRole.READ_ONLY)).isEqualTo(CrmRole.SALES_MANAGER);
        assertThat(CrmRole.parse("nonsense", CrmRole.READ_ONLY)).isEqualTo(CrmRole.READ_ONLY);
        assertThat(CrmRole.parse(null, CrmRole.SALES_REP)).isEqualTo(CrmRole.SALES_REP);
    }

    // ── normalisation ──
    @Test void emailsAndPhones() {
        assertThat(CrmNormalize.email("  Kevin@Acme.COM ")).isEqualTo("kevin@acme.com");
        assertThat(CrmNormalize.email("  ")).isNull();
        assertThat(CrmNormalize.validEmail("a@b.co")).isTrue();
        assertThat(CrmNormalize.validEmail("a@b")).isFalse();
        assertThat(CrmNormalize.validEmail("no spaces@x.com")).isFalse();
        assertThat(CrmNormalize.phoneKey("+91 98765-43210")).isEqualTo(CrmNormalize.phoneKey("098765 43210")).isEqualTo("9876543210");
        assertThat(CrmNormalize.phoneKey("123")).isNull();
        assertThat(CrmNormalize.validPhone("+91 98765 43210")).isTrue();
        assertThat(CrmNormalize.validPhone("call me")).isFalse();
    }

    @Test void domainsFromUrlsAndEmails() {
        assertThat(CrmNormalize.domain("https://www.Acme.com/about")).isEqualTo("acme.com");
        assertThat(CrmNormalize.domain("ceo@acme.com")).isEqualTo("acme.com");
        assertThat(CrmNormalize.domain("acme.com:8080/x")).isEqualTo("acme.com");
        assertThat(CrmNormalize.domain("localhost")).isNull();
        assertThat(CrmNormalize.isFreeMailDomain("gmail.com")).isTrue();
        assertThat(CrmNormalize.isFreeMailDomain("acme.com")).isFalse();
    }

    @Test void companyNameSimilarityIgnoresSuffixesAndCase() {
        assertThat(CrmNormalize.similarity("ABC Technologies Pvt Ltd", "abc technologies")).isEqualTo(1.0);
        assertThat(CrmNormalize.similarity("ABC Technologies", "ABC Technologie")).isGreaterThan(0.9);
        assertThat(CrmNormalize.similarity("ABC Technologies", "Zenith Foods")).isLessThan(0.4);
        assertThat(CrmNormalize.similarity("", "x")).isZero();
    }

    // ── money ──
    @Test void moneyRoundsToTheCurrenciesMinorUnit() {
        assertThat(CrmMoney.round(new BigDecimal("10.005"), "USD")).isEqualByComparingTo("10.01");
        assertThat(CrmMoney.round(new BigDecimal("10.5"), "JPY")).isEqualByComparingTo("11");
        assertThat(CrmMoney.round(new BigDecimal("1500000"), "INR").scale()).isEqualTo(2);
        assertThat(CrmMoney.weighted(new BigDecimal("1500000"), 40, "INR")).isEqualByComparingTo("600000.00");
        assertThat(CrmMoney.validCurrency("INR")).isTrue();
        assertThat(CrmMoney.validCurrency("XXQ")).isFalse();
        assertThat(CrmMoney.weighted(null, 50, "USD")).isEqualByComparingTo("0");
    }

    // ── stages ──
    private static List<StageDef> stages() {
        return List.of(
                new StageDef("new", "Qualification", 1, 10, Type.OPEN, List.of(), List.of()),
                new StageDef("prop", "Proposal", 2, 50, Type.OPEN, List.of("value", "expectedCloseDate"), List.of("neg", "lost")),
                new StageDef("neg", "Negotiation", 3, 75, Type.OPEN, List.of(), List.of()),
                new StageDef("won", "Closed won", 4, 100, Type.WON, List.of(), List.of()),
                new StageDef("lost", "Closed lost", 5, 0, Type.LOST, List.of(), List.of()));
    }

    @Test void allowsAnOrdinaryMove() { assertThat(StageRules.validateMove(stages(), "new", "neg", Set.of(), null, false)).isEmpty(); }

    @Test void requiresFieldsToEnterAStage() {
        assertThat(StageRules.validateMove(stages(), "new", "prop", Set.of("value"), null, false)).singleElement().asString().contains("expected close date");
        assertThat(StageRules.validateMove(stages(), "new", "prop", Set.of("value", "expectedCloseDate"), null, false)).isEmpty();
    }

    @Test void respectsAllowedNext() {
        assertThat(StageRules.validateMove(stages(), "prop", "new", Set.of(), null, false)).singleElement().asString().contains("can only move to");
        assertThat(StageRules.validateMove(stages(), "prop", "neg", Set.of(), null, false)).isEmpty();
    }

    @Test void closedDealsNeedAReopenAndLostNeedsAReason() {
        assertThat(StageRules.validateMove(stages(), "won", "new", Set.of(), null, false)).anyMatch(s -> s.contains("Reopen"));
        assertThat(StageRules.validateMove(stages(), "won", "new", Set.of(), null, true)).isEmpty();
        assertThat(StageRules.validateMove(stages(), "neg", "lost", Set.of(), " ", false)).contains("Say why the deal was lost.");
        assertThat(StageRules.validateMove(stages(), "neg", "lost", Set.of(), "Price", false)).isEmpty();
    }

    @Test void refusesUnknownOrSameStage() {
        assertThat(StageRules.validateMove(stages(), "new", "zzz", Set.of(), null, false)).singleElement().asString().contains("isn't in this pipeline");
        assertThat(StageRules.validateMove(stages(), "new", "new", Set.of(), null, false)).singleElement().asString().contains("already");
    }

    @Test void validatesAPipelineDefinition() {
        assertThat(StageRules.validateStages(stages())).isEmpty();
        assertThat(StageRules.validateStages(List.of())).isNotEmpty();
        assertThat(StageRules.validateStages(List.of(new StageDef("a", "A", 1, 10, Type.OPEN, List.of(), List.of())))).anyMatch(s -> s.contains("won stage")).anyMatch(s -> s.contains("lost stage"));
        assertThat(StageRules.validateStages(List.of(
                new StageDef("a", "A", 1, 10, Type.OPEN, List.of(), List.of("zz")), new StageDef("a", "B", 2, 120, Type.OPEN, List.of(), List.of()),
                new StageDef("w", "W", 3, 90, Type.WON, List.of(), List.of()), new StageDef("l", "L", 4, 5, Type.LOST, List.of(), List.of()))))
                .anyMatch(s -> s.contains("own id")).anyMatch(s -> s.contains("between 0 and 100")).anyMatch(s -> s.contains("won stage must")).anyMatch(s -> s.contains("lost stage must")).anyMatch(s -> s.contains("doesn't exist"));
    }

    // ── scoring ──
    @Test void scoresWithExplanations() {
        Model m = LeadScoring.defaultModel();
        Result r = LeadScoring.score(m, Map.of("jobTitle", "Chief Technology Officer", "emailFreeMail", "false", "phone", "+91 98765 43210", "companyName", "ABC Technologies", "source", "REFERRAL", "budget", 1500000));
        assertThat(r.score()).isEqualTo(15 + 10 + 5 + 5 + 15 + 10 + 10);
        assertThat(r.category()).isEqualTo("HOT");
        assertThat(r.explanation()).extracting(Hit::label).contains("Senior job title", "Came by referral", "Large budget");
    }

    @Test void coldLeadAndFloor() {
        Result r = LeadScoring.score(LeadScoring.defaultModel(), Map.of("emailFreeMail", "true", "unsubscribed", "true"));
        assertThat(r.score()).isZero();            // -25 clamped to the floor
        assertThat(r.category()).isEqualTo("COLD");
    }

    @Test void capsAtTheModelCap() {
        Model m = new Model(1, List.of(new Rule("a", "A", "x", Op.EXISTS, "", 500)), 25, 50, 0, 100);
        assertThat(LeadScoring.score(m, Map.of("x", "y")).score()).isEqualTo(100);
    }

    @Test void operators() {
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.GT, "5", 1), Map.of("a", 6))).isTrue();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.GT, "5", 1), Map.of("a", "x"))).isFalse();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.LT, "5", 1), Map.of("a", 2))).isTrue();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.IN, "x|y", 1), Map.of("a", "Y"))).isTrue();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.NOT_EXISTS, "", 1), Map.of())).isTrue();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.CONTAINS, "dir|vp", 1), Map.of("a", "Sales Director"))).isTrue();
        assertThat(LeadScoring.matches(new Rule("r", "r", "a", Op.EQUALS, "x", 1), Map.of())).isFalse();
    }

    @Test void decayTakesPointsOffForInactiveWeeksButNotBelowTheFloor() {
        Model m = LeadScoring.defaultModel();
        assertThat(LeadScoring.decay(m, 40, 20, 5)).isEqualTo(30);     // 2 full weeks
        assertThat(LeadScoring.decay(m, 8, 70, 5)).isZero();
        assertThat(LeadScoring.decay(m, 40, -3, 5)).isEqualTo(40);
    }
}
