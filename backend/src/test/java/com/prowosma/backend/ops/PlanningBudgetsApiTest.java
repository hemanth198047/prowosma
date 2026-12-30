package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PLN-010: budgets by account, department, cost centre, project and item; versions; submit, validate and approve by different people; one effective baseline; variance, alerts, drivers and rolling windows. */
class PlanningBudgetsApiTest extends OpsApiTestBase {
    static final String B = "/api/planning/budgets", ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach void clean() throws Exception {
        for (String c : new String[]{"pl_plans", "pl_items", "pl_budgets", "pl_budget_versions", "acc_budgets", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "ops_audit", "ops_counters"}) mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
    }

    static String months(String v, int n) { StringBuilder s = new StringBuilder("["); for (int i = 0; i < n; i++) s.append(i == 0 ? "" : ",").append(v); return s.append("]").toString(); }
    String annual() throws Exception {
        String id = owner(post(B), "{\"name\":\"FY2025 budget\",\"type\":\"ANNUAL\",\"year\":2025}", 201).get("id").asText();
        owner(put(B + "/" + id + "/settings"), "{\"owners\":{\"Sales\":\"" + memberEmail + "\"}}", 200);
        return id;
    }
    String linesJson(String revenue, String expense) {
        return "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("4100") + "\",\"costCentre\":\"CC-1\",\"project\":\"Alpha\",\"item\":\"Widgets\",\"amounts\":" + months(revenue, 12) + "},{\"accountId\":\"" + ids.get("5300") + "\",\"costCentre\":\"CC-1\",\"amounts\":" + months(expense, 12) + "}]}";
    }
    /** Department owner (member) submits, admin validates, owner approves: three different people. */
    String approvedVersion(String id, String scenario, String revenue, String expense, String copyFrom, String note) throws Exception {
        String body = "{\"scenario\":\"" + scenario + "\"" + (copyFrom == null ? "" : ",\"copyFrom\":\"" + copyFrom + "\",\"changeNote\":\"" + note + "\"") + "}";
        String vid = member(post(B + "/" + id + "/versions"), body, 201).get("id").asText();
        member(put(B + "/" + id + "/versions/" + vid + "/lines"), linesJson(revenue, expense), 200);
        member(post(B + "/" + id + "/versions/" + vid + "/submit"), null, 200);
        admin(post(B + "/" + id + "/versions/" + vid + "/validate"), null, 200);
        owner(post(B + "/" + id + "/versions/" + vid + "/approve"), null, 200);
        return vid;
    }

    @Test void workflowNeedsThreePeopleAndOnlyOneVersionIsEffective() throws Exception {
        String id = annual();
        String v1 = member(post(B + "/" + id + "/versions"), "{\"scenario\":\"Base\"}", 201).get("id").asText();
        assertThat(code(member(put(B + "/" + id + "/versions/" + v1 + "/lines"), linesJson("1000", "400").replace("\"Sales\"", "\"Operations\""), 403))).as("not their department").isNotNull();
        member(put(B + "/" + id + "/versions/" + v1 + "/lines"), linesJson("1000", "400"), 200);
        assertThat(code(admin(post(B + "/" + id + "/versions/" + v1 + "/validate"), null, 409))).as("not submitted yet").isEqualTo("BAD_STATE");
        member(post(B + "/" + id + "/versions/" + v1 + "/submit"), null, 200);
        assertThat(code(member(post(B + "/" + id + "/versions/" + v1 + "/validate"), null, 403)) ).isNotNull();
        assertThat(code(member(put(B + "/" + id + "/versions/" + v1 + "/lines"), linesJson("1", "1"), 409))).as("submitted = locked").isEqualTo("LOCKED");
        assertThat(code(admin(post(B + "/" + id + "/versions/" + v1 + "/approve"), null, 409))).as("must be validated first").isEqualTo("BAD_STATE");
        admin(post(B + "/" + id + "/versions/" + v1 + "/validate"), null, 200);
        assertThat(code(admin(post(B + "/" + id + "/versions/" + v1 + "/approve"), null, 409))).as("validator can't approve").isEqualTo("SAME_PERSON");
        JsonNode ok = owner(post(B + "/" + id + "/versions/" + v1 + "/approve"), null, 200);
        assertThat(ok.get("publishedToAccounting").asBoolean()).isTrue();
        assertThat(ok.get("status").asText()).isEqualTo("APPROVED");
        JsonNode bva = owner(get(ACC + "/reports/budget-vs-actual?year=2025"), null, 200);
        assertThat(bva.get("months").get(0).get("budgetRevenue").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(code(member(put(B + "/" + id + "/versions/" + v1 + "/lines"), linesJson("1", "1"), 409))).isEqualTo("LOCKED");

        // a change is a new version with a note; approving it supersedes the first
        assertThat(code(member(post(B + "/" + id + "/versions"), "{\"scenario\":\"Base\",\"copyFrom\":\"" + v1 + "\"}", 400))).isEqualTo("CHANGE_NOTE");
        String v2 = approvedVersion(id, "Base", "1200", "400", v1, "Raise sales after Q1");
        JsonNode b = owner(get(B + "/" + id), null, 200);
        assertThat(b.get("effectiveVersion").asInt()).isEqualTo(2);
        assertThat(b.get("effectiveVersionId").asText()).isEqualTo(v2);
        assertThat(b.get("versions").get(0).get("status").asText()).isEqualTo("SUPERSEDED");
        assertThat(b.get("versions").get(1).get("changeNote").asText()).isEqualTo("Raise sales after Q1");
        JsonNode cmp = owner(get(B + "/" + id + "/compare?from=" + v1 + "&to=" + v2), null, 200);
        assertThat(cmp.get("changes")).hasSize(1);
        assertThat(cmp.get("changes").get(0).get("change").decimalValue()).isEqualByComparingTo("2400.00");
        assertThat(owner(get(ACC + "/reports/budget-vs-actual?year=2025"), null, 200).get("months").get(0).get("budgetRevenue").decimalValue()).isEqualByComparingTo("1200.00");
        // a second named scenario can exist without becoming effective
        String s2 = member(post(B + "/" + id + "/versions"), "{\"scenario\":\"Stretch\"}", 201).get("id").asText();
        assertThat(owner(get(B + "/" + id), null, 200).get("effectiveVersionId").asText()).isEqualTo(v2);
        assertThat(s2).isNotEqualTo(v2);
    }

    @Test void returnedVersionsCanBeFixedAndSeparationCanBeSwitchedOffByAManager() throws Exception {
        String id = annual();
        String v = member(post(B + "/" + id + "/versions"), "{\"scenario\":\"Base\"}", 201).get("id").asText();
        member(put(B + "/" + id + "/versions/" + v + "/lines"), linesJson("100", "50"), 200);
        member(post(B + "/" + id + "/versions/" + v + "/submit"), null, 200);
        assertThat(code(admin(post(B + "/" + id + "/versions/" + v + "/return"), "{}", 400))).isNotNull();
        JsonNode r = admin(post(B + "/" + id + "/versions/" + v + "/return"), "{\"reason\":\"Rent looks low\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("RETURNED"); assertThat(r.get("returnReason").asText()).isEqualTo("Rent looks low");
        member(put(B + "/" + id + "/versions/" + v + "/lines"), linesJson("100", "60"), 200);
        owner(put(B + "/" + id + "/settings"), "{\"separateDuties\":false}", 200);
        owner(post(B + "/" + id + "/versions/" + v + "/submit"), null, 200);
        owner(post(B + "/" + id + "/versions/" + v + "/validate"), null, 200);
        owner(post(B + "/" + id + "/versions/" + v + "/approve"), null, 200);
        assertThat(owner(get(B + "/" + id + "/versions/" + v), null, 200).get("history").size()).as("every step is on the history").isGreaterThanOrEqualTo(5);
        assertThat(code(member(put(B + "/" + id + "/settings"), "{\"separateDuties\":true}", 403))).isNotNull();
    }

    @Test void linesAreValidated() throws Exception {
        String id = annual();
        String v = member(post(B + "/" + id + "/versions"), "{}", 201).get("id").asText();
        String url = B + "/" + id + "/versions/" + v + "/lines";
        assertThat(code(member(put(url), "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("4100") + "\",\"amounts\":" + months("1", 11) + "}]}", 400))).isEqualTo("AMOUNTS");
        assertThat(code(member(put(url), "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"amounts\":" + months("1", 12) + "}]}", 400))).isEqualTo("ACCOUNT_TYPE");
        assertThat(code(member(put(url), "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"nope\",\"amounts\":" + months("1", 12) + "}]}", 400))).isEqualTo("ACCOUNT");
        String dup = "{\"accountId\":\"" + ids.get("4100") + "\",\"costCentre\":\"A\",\"amounts\":" + months("1", 12) + "}";
        assertThat(code(member(put(url), "{\"department\":\"Sales\",\"lines\":[" + dup + "," + dup + "]}", 400))).isEqualTo("DUPLICATE_LINE");
        assertThat(code(member(put(url), "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("4100") + "\",\"amounts\":" + months("\"x\"", 12) + "}]}", 400))).isNotNull();
        assertThat(code(member(post(B + "/" + id + "/versions/" + v + "/submit"), null, 400))).as("no lines").isEqualTo("NO_LINES");
        assertThat(code(member(post(B), "{\"name\":\"x\",\"year\":2025}", 403))).isNotNull();
        assertThat(code(owner(post(B), "{\"name\":\"x\",\"type\":\"ROLLING\",\"startMonth\":\"2025-01\",\"months\":30}", 400))).isEqualTo("MONTHS");
    }

    @Test void varianceUsesAccrualActualsByAccountAndAlertsBeyondTheThreshold() throws Exception {
        owner(post(ACC + "/journals"), "{\"date\":\"2025-01-10\",\"memo\":\"t\",\"idempotencyKey\":\"a1\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"debit\":1000},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":1000}]}", 201);
        owner(post(ACC + "/journals"), "{\"date\":\"2025-02-10\",\"memo\":\"t\",\"idempotencyKey\":\"a2\",\"lines\":[{\"accountId\":\"" + ids.get("5300") + "\",\"debit\":500},{\"accountId\":\"" + ids.get("1120") + "\",\"credit\":500}]}", 201);
        String id = annual();
        assertThat(code(owner(get(B + "/" + id + "/variance"), null, 409))).isEqualTo("NO_BASELINE");
        approvedVersion(id, "Base", "1000", "500", null, null);
        JsonNode v = owner(get(B + "/" + id + "/variance"), null, 200);
        assertThat(v.get("monthsCompared").asInt()).isEqualTo(12);
        JsonNode rev = null, exp = null;
        for (JsonNode r : v.get("rows")) { if (r.get("accountCode").asText().equals("4100")) rev = r; if (r.get("accountCode").asText().equals("5300")) exp = r; }
        assertThat(rev.get("budget").decimalValue()).isEqualByComparingTo("12000.00");
        assertThat(rev.get("actual").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(rev.get("variance").decimalValue()).isEqualByComparingTo("-11000.00");
        assertThat(rev.get("unfavourable").asBoolean()).isTrue(); assertThat(rev.get("alert").asBoolean()).isTrue();
        assertThat(exp.get("actual").decimalValue()).isEqualByComparingTo("500.00");
        assertThat(v.get("alerts")).hasSize(2);
        owner(put(B + "/" + id + "/settings"), "{\"alertPercent\":99}", 200);
        assertThat(owner(get(B + "/" + id + "/variance"), null, 200).get("alerts")).as("-91.7% and -91.7% are inside 99%").isEmpty();
        assertThat(v.get("dimensions").asText()).contains("by account");
    }

    @Test void cashBasisIsFlaggedAsPendingAndCountsOnlyReconciledMovements() throws Exception {
        owner(post(ACC + "/journals"), "{\"date\":\"2025-01-10\",\"memo\":\"t\",\"idempotencyKey\":\"c1\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"debit\":1000},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":1000}]}", 201);
        String id = annual();
        approvedVersion(id, "Base", "1000", "500", null, null);
        owner(put(B + "/" + id + "/settings"), "{\"basis\":\"CASH\"}", 200);
        assertThat(code(owner(get(B + "/" + id + "/variance"), null, 409))).isEqualTo("CASH_NOT_SET");
        owner(put(ACC + "/settings/cash-accounts"), "{\"accountIds\":[\"" + ids.get("1120") + "\"]}", 200);
        JsonNode v = owner(get(B + "/" + id + "/variance"), null, 200);
        assertThat(v.get("basisNote").asText()).contains("KI-119");
        JsonNode rev = null; for (JsonNode r : v.get("rows")) if (r.get("accountCode").asText().equals("4100")) rev = r;
        assertThat(rev.get("actual").decimalValue()).as("not reconciled yet, so not counted").isEqualByComparingTo("0.00");
        assertThat(owner(get(B + "/" + id), null, 200).get("basisNote").asText()).contains("KI-119");
    }

    @Test void aLineCanBeDrivenByAPlanningDriverAndRefreshedWhenItChanges() throws Exception {
        String plan = owner(post("/api/planning/plans"), "{\"name\":\"FY25\",\"year\":2025,\"currency\":\"INR\",\"openingCash\":\"0\"}", 201).get("id").asText();
        owner(put("/api/planning/plans/" + plan + "/scenarios/Base/drivers"), "{\"headcount\":10}", 200);
        String id = annual();
        String v = member(post(B + "/" + id + "/versions"), "{}", 201).get("id").asText();
        String line = "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("5300") + "\",\"driver\":{\"planId\":\"" + plan + "\",\"scenario\":\"Base\",\"name\":\"headcount\",\"rate\":\"150\"}}]}";
        JsonNode r = member(put(B + "/" + id + "/versions/" + v + "/lines"), line, 200);
        assertThat(r.get("lines").get(0).get("amounts").get(3).decimalValue()).isEqualByComparingTo("1500.00");
        assertThat(code(member(put(B + "/" + id + "/versions/" + v + "/lines"), line.replace("headcount", "nope"), 400))).isEqualTo("DRIVER");
        owner(put("/api/planning/plans/" + plan + "/scenarios/Base/drivers"), "{\"headcount\":12}", 200);
        JsonNode f = owner(post(B + "/" + id + "/versions/" + v + "/refresh-drivers"), null, 200);
        assertThat(f.get("refreshed").asInt()).isEqualTo(1);
        assertThat(f.get("lines").get(0).get("amounts").get(0).decimalValue()).isEqualByComparingTo("1800.00");
        assertThat(code(member(post(B + "/" + id + "/versions/" + v + "/refresh-drivers"), null, 403))).isNotNull();
    }

    @Test void rollingBudgetsRollForwardOneMonthAndDoNotTouchTheYearsBudget() throws Exception {
        String id = owner(post(B), "{\"name\":\"Rolling 3\",\"type\":\"ROLLING\",\"startMonth\":\"2025-01\",\"months\":3}", 201).get("id").asText();
        owner(put(B + "/" + id + "/settings"), "{\"owners\":{\"Sales\":\"" + memberEmail + "\"}}", 200);
        String v = member(post(B + "/" + id + "/versions"), "{}", 201).get("id").asText();
        member(put(B + "/" + id + "/versions/" + v + "/lines"), "{\"department\":\"Sales\",\"lines\":[{\"accountId\":\"" + ids.get("4100") + "\",\"amounts\":[\"10\",\"20\",\"30\"]}]}", 200);
        member(post(B + "/" + id + "/versions/" + v + "/submit"), null, 200);
        admin(post(B + "/" + id + "/versions/" + v + "/validate"), null, 200);
        assertThat(owner(post(B + "/" + id + "/versions/" + v + "/approve"), null, 200).get("publishedToAccounting").asBoolean()).isFalse();
        owner(post(B + "/" + id + "/versions/" + v + "/roll"), null, 201);
        JsonNode b = owner(get(B + "/" + id), null, 200);
        String next = b.get("versions").get(1).get("id").asText();
        JsonNode nv = owner(get(B + "/" + id + "/versions/" + next), null, 200);
        assertThat(nv.get("startMonth").asText()).isEqualTo("2025-02");
        assertThat(nv.get("lines").get(0).get("amounts").get(0).decimalValue()).isEqualByComparingTo("20.00");
        assertThat(nv.get("lines").get(0).get("amounts").get(2).decimalValue()).isEqualByComparingTo("30.00");
        assertThat(nv.get("status").asText()).isEqualTo("DRAFT");
        assertThat(owner(get(B + "/" + id), null, 200).get("effectiveVersionId").asText()).as("the approved window stays the baseline until the roll is approved").isEqualTo(v);
    }

    @Test void anotherWorkspaceSeesNothing() throws Exception {
        String id = annual();
        String v = member(post(B + "/" + id + "/versions"), "{}", 201).get("id").asText();
        assertThat(outsider(get(B), null, 200)).isEmpty();
        outsider(get(B + "/" + id), null, 404);
        outsider(get(B + "/" + id + "/versions/" + v), null, 404);
        outsider(post(B + "/" + id + "/versions/" + v + "/submit"), null, 404);
        outsider(get(B + "/" + id + "/variance"), null, 404);
    }
}
