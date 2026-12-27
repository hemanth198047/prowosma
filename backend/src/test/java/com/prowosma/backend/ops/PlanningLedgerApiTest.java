package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PLN-010: formulas for lines, actuals read from the posted ledger, and an approved plan published as the year's budget and compared with the ledger. */
class PlanningLedgerApiTest extends OpsApiTestBase {
    static final String P = "/api/planning/plans", ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach void clean() throws Exception {
        for (String c : new String[]{"pl_plans", "pl_items", "acc_budgets", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"}) mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
    }
    void journal(String date, String key, String debit, String credit, String amount) throws Exception {
        owner(post(ACC + "/journals"), "{\"date\":\"" + date + "\",\"memo\":\"t\",\"idempotencyKey\":\"" + key + "\",\"lines\":[{\"accountId\":\"" + ids.get(debit) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(credit) + "\",\"credit\":" + amount + "}]}", 201);
    }
    void ledger() throws Exception {
        journal("2025-01-10", "j1", "1120", "4100", "1000"); journal("2025-01-20", "j2", "5300", "1120", "400");
        journal("2025-02-05", "j3", "1120", "4100", "2000");
    }
    String plan(String year, String currency, String linesJson) throws Exception {
        String id = owner(post(P), "{\"name\":\"FY" + year + "\",\"year\":" + year + ",\"currency\":\"" + currency + "\",\"openingCash\":\"0\"}", 201).get("id").asText();
        owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":100,\"price\":50,\"churn\":0}", 200);
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":" + linesJson + "}", 200);
        return id;
    }
    static final String FLAT = "[{\"type\":\"REVENUE\",\"name\":\"Sales\",\"monthly\":[1500,1500,1500,1500,1500,1500,1500,1500,1500,1500,1500,1500]},{\"type\":\"EXPENSE\",\"name\":\"Rent\",\"monthly\":[500,500,500,500,500,500,500,500,500,500,500,500]}]";

    @Test void aLineCanBeAFormulaOverDriversAndTheMonthNumber() throws Exception {
        String f = "[{\"type\":\"REVENUE\",\"name\":\"Sales\",\"formula\":\"units * price * (1 + month * 0.1)\"}]";
        String id = plan("2025", "INR", f);
        JsonNode r = owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200);
        assertThat(r.get("months").get(0).get("revenue").decimalValue()).isEqualByComparingTo("5500.00");    // 5000 x 1.1
        assertThat(r.get("months").get(2).get("revenue").decimalValue()).isEqualByComparingTo("6500.00");
        assertThat(r.get("revenue").decimalValue()).as("5000 x (12 + 0.1 x 78)").isEqualByComparingTo("99000.00");
        JsonNode s = owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=price&steps=10"), null, 200);
        assertThat(s.get(0).get("difference").decimalValue()).as("price +10% moves revenue by a tenth").isEqualByComparingTo("9900.00");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"X\",\"formula\":\"units * nope\"}]}", 400))).isEqualTo("INVALID_FORMULA");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"X\",\"formula\":\"units / (month - 3)\"}]}", 400))).as("divides by zero in March").isEqualTo("INVALID_FORMULA");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"X\",\"formula\":\"units *\"}]}", 400))).isEqualTo("INVALID_FORMULA");
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"Ratio\",\"formula\":\"units / (churn - 2)\"}]}", 200);
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":100,\"price\":50,\"churn\":2}", 409))).as("a driver change that would break the formula").isEqualTo("FORMULA_BREAKS");
    }

    @Test void actualsAreReadFromTheLedgerMonthByMonthAndTypedMonthsAreKept() throws Exception {
        ledger();
        String id = plan("2025", "INR", FLAT);
        owner(put(P + "/" + id + "/actuals/4"), "{\"revenue\":\"700\",\"expense\":\"300\"}", 200);
        JsonNode r = owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);
        assertThat(r.get("filled")).extracting(JsonNode::asInt).containsExactly(1, 2);
        assertThat(r.get("noActivity")).extracting(JsonNode::asInt).contains(3, 5, 12);
        assertThat(r.get("keptTyped")).extracting(JsonNode::asInt).containsExactly(4);
        JsonNode f = owner(get(P + "/" + id + "/scenarios/Base/result?forecast=true"), null, 200);
        assertThat(f.get("months").get(0).get("actual").asBoolean()).isTrue();
        assertThat(f.get("months").get(0).get("revenue").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(f.get("months").get(0).get("expense").decimalValue()).isEqualByComparingTo("400.00");
        assertThat(f.get("months").get(1).get("revenue").decimalValue()).isEqualByComparingTo("2000.00");
        assertThat(f.get("months").get(2).get("actual").asBoolean()).as("no postings: still the plan").isFalse();
        assertThat(f.get("months").get(3).get("revenue").decimalValue()).as("typed month kept").isEqualByComparingTo("700.00");
        JsonNode saved = owner(get(P + "/" + id), null, 200);
        assertThat(saved.get("actuals").get("1").get("source").asText()).isEqualTo("ACCOUNTING");
        owner(post(P + "/" + id + "/actuals/from-accounting"), "{\"overwrite\":true}", 200);
        assertThat(owner(get(P + "/" + id), null, 200).get("actuals").get("4").get("revenue").decimalValue()).as("nothing posted in April, so the typed month stays").isEqualByComparingTo("700.00");
        journal("2025-01-25", "j9", "1120", "4100", "500");
        owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);   // months read from the ledger are refreshed without overwrite
        assertThat(owner(get(P + "/" + id), null, 200).get("actuals").get("1").get("revenue").decimalValue()).isEqualByComparingTo("1500.00");
    }

    @Test void aLineNamingItsAccountsIsComparedWithThoseAccountsAndTheRestIsShownApart() throws Exception {
        ledger();
        String lines = "[{\"type\":\"REVENUE\",\"name\":\"Sales\",\"accounts\":[\"4100\"],\"monthly\":[1500,1500,1500,1500,1500,1500,1500,1500,1500,1500,1500,1500]},{\"type\":\"EXPENSE\",\"name\":\"Rent\",\"monthly\":[500,500,500,500,500,500,500,500,500,500,500,500]}]";
        String id = plan("2025", "INR", lines);
        JsonNode r = owner(post(P + "/" + id + "/scenarios/Base/line-actuals"), "{}", 200);
        assertThat(r.get("lines")).hasSize(1);
        JsonNode sales = r.get("lines").get(0);
        assertThat(sales.get("months").get(0).get("actual").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(sales.get("months").get(0).get("variance").decimalValue()).isEqualByComparingTo("-500.00");
        assertThat(sales.get("months").get(1).get("actual").decimalValue()).isEqualByComparingTo("2000.00");
        assertThat(sales.get("actualTotal").decimalValue()).isEqualByComparingTo("3000.00");
        assertThat(sales.get("planTotal").decimalValue()).as("12 months, all past").isEqualByComparingTo("18000.00");
        assertThat(r.get("notOnAnyLine").get("expense").decimalValue()).as("the 400 of expense no line names").isEqualByComparingTo("400.00");
        assertThat(r.get("notOnAnyLine").get("revenue").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(owner(get(P + "/" + id), null, 200).get("scenarios").get(0).get("lines").get(0).get("accounts").get(0).asText()).isEqualTo("4100");
    }

    @Test void accountNamesAreCheckedAndAnAccountCannotBeOnTwoLines() throws Exception {
        String id = plan("2025", "INR", FLAT);
        String one = "{\"type\":\"REVENUE\",\"name\":\"A\",\"accounts\":[\"%s\"],\"monthly\":[1,1,1,1,1,1,1,1,1,1,1,1]}";
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[" + one.formatted("9999") + "]}", 400))).isEqualTo("UNKNOWN_ACCOUNT");
        String two = "{\"lines\":[" + one.formatted("4100") + "," + one.formatted("4100").replace("\"A\"", "\"B\"") + "]}";
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), two, 400))).isEqualTo("ACCOUNT_TWICE");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[" + one.formatted("5300") + "]}", 400))).as("an expense account on a revenue line").isEqualTo("WRONG_ACCOUNT_TYPE");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[" + one.formatted("4100").replace("REVENUE", "EXPENSE") + "]}", 400))).as("an income account on an expense line").isEqualTo("WRONG_ACCOUNT_TYPE");
        String group = mongoTemplate.findAll(org.bson.Document.class, "acc_accounts").stream().filter(a -> Boolean.TRUE.equals(a.getBoolean("group")) && "INCOME".equals(a.getString("rootType"))).map(a -> a.getString("code")).findFirst().orElseThrow();
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[" + one.formatted(group) + "]}", 400))).as("a group heading").isEqualTo("GROUP_ACCOUNT");
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"CAPEX\",\"name\":\"Press\",\"accounts\":[\"1200\"],\"monthly\":[1,1,1,1,1,1,1,1,1,1,1,1]}]}", 400))).isEqualTo("CAPEX_NOT_IN_PL");
        assertThat(code(owner(post(P + "/" + id + "/scenarios/Base/line-actuals"), "{}", 409))).as("no line names accounts").isEqualTo("NO_MAPPED_LINES");
        member(post(P + "/" + id + "/scenarios/Base/line-actuals"), "{}", 403);
        outsider(post(P + "/" + id + "/scenarios/Base/line-actuals"), "{}", 404);
    }

    @Test void theFutureAndAnotherCurrencyAndNonManagersAreRefused() throws Exception {
        ledger();
        String usd = plan("2025", "USD", FLAT);
        assertThat(code(owner(post(P + "/" + usd + "/actuals/from-accounting"), "{}", 409))).isEqualTo("CURRENCY_DIFFERS");
        String future = plan("2027", "INR", FLAT);
        JsonNode r = owner(post(P + "/" + future + "/actuals/from-accounting"), "{}", 200);
        assertThat(r.get("filled")).isEmpty(); assertThat(r.get("notOver")).hasSize(12);
        member(post(P + "/" + future + "/actuals/from-accounting"), "{}", 403);
        outsider(post(P + "/" + future + "/actuals/from-accounting"), "{}", 404);
    }

    @Test void anApprovedPlanBecomesTheBudgetAndIsComparedWithTheLedger() throws Exception {
        ledger();
        String id = plan("2025", "INR", FLAT);
        assertThat(code(owner(post(P + "/" + id + "/budget/publish"), "{\"scenario\":\"Base\"}", 409))).isEqualTo("NOT_APPROVED");
        owner(post(P + "/" + id + "/submit"), null, 200); admin(post(P + "/" + id + "/approve"), null, 200);
        member(post(P + "/" + id + "/budget/publish"), "{\"scenario\":\"Base\"}", 403);
        owner(post(P + "/" + id + "/budget/publish"), "{\"scenario\":\"Base\"}", 200);
        assertThat(mongoTemplate.getCollection("acc_budgets").countDocuments()).isEqualTo(1);
        JsonNode v = owner(get(P + "/" + id + "/budget/variance"), null, 200);
        assertThat(v.get("fromThisPlan").asBoolean()).isTrue();
        assertThat(v.get("months").get(0).get("budgetRevenue").decimalValue()).isEqualByComparingTo("1500.00");
        assertThat(v.get("months").get(0).get("actualRevenue").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(v.get("months").get(0).get("revenueVariance").decimalValue()).isEqualByComparingTo("-500.00");
        assertThat(v.get("months").get(0).get("expenseVariance").decimalValue()).isEqualByComparingTo("-100.00");
        assertThat(v.get("toDate").get("budgetRevenue").decimalValue()).as("only months that have ended").isEqualByComparingTo("18000.00");
        assertThat(v.get("toDate").get("actualRevenue").decimalValue()).isEqualByComparingTo("3000.00");
        // a newer approved plan for the same year replaces the budget; the old plan then says it is no longer the budget
        String id2 = owner(post(P), "{\"name\":\"FY2025 v2\",\"year\":2025,\"currency\":\"INR\",\"copyOf\":\"" + id + "\"}", 201).get("id").asText();
        owner(post(P + "/" + id2 + "/submit"), null, 200); admin(post(P + "/" + id2 + "/approve"), null, 200);
        owner(post(P + "/" + id2 + "/budget/publish"), "{\"scenario\":\"Base\"}", 200);
        assertThat(mongoTemplate.getCollection("acc_budgets").countDocuments()).isEqualTo(1);
        assertThat(owner(get(P + "/" + id + "/budget/variance"), null, 200).get("fromThisPlan").asBoolean()).isFalse();
        outsider(get(P + "/" + id + "/budget/variance"), null, 404);
    }

    @Test void aBranchNotTakenIsNeverWorkedOutAndZeroDriversAndTheWordMonthAreHandled() throws Exception {
        String id = plan("2025", "INR", "[{\"type\":\"REVENUE\",\"name\":\"S\",\"formula\":\"if(month == 3, 0, units / (month - 3))\"}]");
        assertThat(owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200).get("months").get(2).get("revenue").decimalValue()).isEqualByComparingTo("0.00");
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"Late\",\"formula\":\"units / (month - 3)\",\"startMonth\":4}]}", 200);   // March is before it starts
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"month\":5}", 400))).isEqualTo("INVALID_DRIVER");
        owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":0,\"price\":50,\"churn\":0}", 200);   // zero is a normal input
    }

    @Test void aYearThatStartsInAprilReadsTheRightCalendarMonthsAndStaleLedgerFiguresAreCleared() throws Exception {
        journal("2025-04-10", "a1", "1120", "4100", "700");           // plan month 1
        journal("2025-05-10", "a2", "1120", "4100", "900");           // plan month 2
        String id = owner(post(P), "{\"name\":\"FY25-26\",\"year\":2025,\"startMonth\":4,\"currency\":\"INR\",\"openingCash\":\"0\"}", 201).get("id").asText();
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":" + FLAT + "}", 200);
        JsonNode res = owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200);
        assertThat(res.get("months").get(0).get("calendar").asText()).isEqualTo("2025-04"); assertThat(res.get("months").get(11).get("calendar").asText()).isEqualTo("2026-03");
        JsonNode r = owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);
        assertThat(r.get("filled")).extracting(JsonNode::asInt).containsExactly(1, 2);
        assertThat(owner(get(P + "/" + id), null, 200).get("actuals").get("1").get("revenue").decimalValue()).isEqualByComparingTo("700.00");
        // the ledger no longer shows the first month's entry (taken out here to stand for a reversal to nothing): the old figure must not stay
        assertThat(mongoTemplate.getCollection("acc_journal_entries").deleteMany(new org.bson.Document("date", "2025-04-10")).getDeletedCount()).isEqualTo(1);
        JsonNode again = owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);
        assertThat(again.get("cleared")).extracting(JsonNode::asInt).containsExactly(1);
        assertThat(owner(get(P + "/" + id), null, 200).get("actuals").has("1")).isFalse();
        assertThat(owner(get(P + "/" + id), null, 200).get("actuals").get("2").get("revenue").decimalValue()).isEqualByComparingTo("900.00");
    }

    @Test void aNewVersionForAnotherYearDoesNotCarryActualsAndApprovalSurvivesALedgerRead() throws Exception {
        ledger();
        String id = plan("2025", "INR", FLAT);
        owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);
        String next = owner(post(P), "{\"name\":\"FY2026\",\"year\":2026,\"currency\":\"INR\",\"copyOf\":\"" + id + "\"}", 201).get("id").asText();
        assertThat(owner(get(P + "/" + next), null, 200).get("actuals").size()).isZero();
        owner(post(P + "/" + id + "/submit"), null, 200); admin(post(P + "/" + id + "/approve"), null, 200);
        owner(post(P + "/" + id + "/actuals/from-accounting"), "{\"overwrite\":true}", 200);
        assertThat(owner(get(P + "/" + id), null, 200).get("status").asText()).as("reading the ledger leaves the approval alone").isEqualTo("APPROVED");
    }

    @Test void theAccountingReportShowsTheSameBudgetAgainstActual() throws Exception {
        ledger();
        String id = plan("2025", "INR", FLAT);
        owner(post(P + "/" + id + "/submit"), null, 200); admin(post(P + "/" + id + "/approve"), null, 200);
        owner(post(P + "/" + id + "/budget/publish"), "{\"scenario\":\"Base\"}", 200);
        JsonNode v = owner(get(ACC + "/reports/budget-vs-actual?year=2025"), null, 200);
        assertThat(v.get("months").get(0).get("revenueVariance").decimalValue()).isEqualByComparingTo("-500.00");
        assertThat(v.get("toDate").get("actualRevenue").decimalValue()).isEqualByComparingTo("3000.00");
        assertThat(code(owner(get(ACC + "/reports/budget-vs-actual?year=2030"), null, 404))).isEqualTo("NOT_FOUND");
        outsider(get(ACC + "/reports/budget-vs-actual?year=2025"), null, 404);
    }

    @Test void aNewVersionKeepsTheAprilYearAndItsActualsWhenTheYearIsTheSame() throws Exception {
        journal("2025-04-10", "a1", "1120", "4100", "700");
        String id = owner(post(P), "{\"name\":\"FY25-26\",\"year\":2025,\"startMonth\":4,\"currency\":\"INR\",\"openingCash\":\"0\"}", 201).get("id").asText();
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":" + FLAT + "}", 200);
        owner(post(P + "/" + id + "/actuals/from-accounting"), "{}", 200);
        String v2 = owner(post(P), "{\"name\":\"FY25-26 v2\",\"year\":2025,\"currency\":\"INR\",\"copyOf\":\"" + id + "\"}", 201).get("id").asText();
        JsonNode r = owner(get(P + "/" + v2 + "/scenarios/Base/result"), null, 200);
        assertThat(r.get("months").get(0).get("calendar").asText()).as("still April").isEqualTo("2025-04");
        assertThat(owner(get(P + "/" + v2), null, 200).get("actuals").has("1")).isTrue();
        String jan = owner(post(P), "{\"name\":\"X\",\"year\":2025,\"startMonth\":1,\"currency\":\"INR\",\"copyOf\":\"" + id + "\"}", 201).get("id").asText();
        assertThat(owner(get(P + "/" + jan + "/scenarios/Base/result"), null, 200).get("months").get(0).get("calendar").asText()).as("told otherwise").isEqualTo("2025-01");
        assertThat(owner(get(P + "/" + jan), null, 200).get("actuals").size()).as("the months no longer line up, so actuals are not carried").isZero();
    }

    @Test void departmentTotalsAndTheHeadcountPlanFollowTheLines() throws Exception {
        String id = plan("2025", "INR", "[{\"type\":\"REVENUE\",\"name\":\"Sales\",\"department\":\"Sales\",\"monthly\":[100,100,100,100,100,100,100,100,100,100,100,100]},"
            + "{\"type\":\"HIRING\",\"name\":\"Reps\",\"department\":\"Sales\",\"monthly\":[10,10,10,10,10,10,10,10,10,10,10,10],\"headcount\":3,\"startMonth\":7},"
            + "{\"type\":\"EXPENSE\",\"name\":\"Tools\",\"department\":\"Engineering\",\"monthly\":[5,5,5,5,5,5,5,5,5,5,5,5]},"
            + "{\"type\":\"CAPEX\",\"name\":\"Laptops\",\"monthly\":[0,0,0,0,0,0,0,0,0,0,0,50]}]");
        owner(put(P + "/" + id + "/scenarios/Base/team"), "{\"Sales\":4,\"Engineering\":10}", 200);
        JsonNode r = owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200);
        JsonNode sales = null, eng = null, un = null;
        for (JsonNode d : r.get("departments")) { if (d.get("department").asText().equals("Sales")) sales = d; if (d.get("department").asText().equals("Engineering")) eng = d; if (d.get("department").asText().equals("Unassigned")) un = d; }
        assertThat(sales.get("revenue").decimalValue()).isEqualByComparingTo("1200.00");
        assertThat(sales.get("expense").decimalValue()).as("3 reps x 10 for 6 months").isEqualByComparingTo("180.00");
        assertThat(eng.get("expense").decimalValue()).isEqualByComparingTo("60.00");
        assertThat(un.get("capex").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(r.get("expense").decimalValue()).as("departments add up to the plan").isEqualByComparingTo("290.00");
        JsonNode sh = null; for (JsonNode h : r.get("headcount")) if (h.get("department").asText().equals("Sales")) sh = h;
        assertThat(sh.get("months").get(5).asInt()).isEqualTo(4); assertThat(sh.get("months").get(6).asInt()).as("4 now plus 3 hired in July").isEqualTo(7); assertThat(sh.get("atYearEnd").asInt()).isEqualTo(7);
        member(put(P + "/" + id + "/scenarios/Base/team"), "{\"Sales\":1}", 403);
        assertThat(code(owner(put(P + "/" + id + "/scenarios/Base/team"), "{\"Sales\":-1}", 400))).isEqualTo("INVALID_NUMBER");
        owner(post(P + "/" + id + "/scenarios"), "{\"name\":\"Slow\",\"copyFrom\":\"Base\"}", 200);
        JsonNode slow = owner(get(P + "/" + id + "/scenarios/Slow/result"), null, 200);
        assertThat(slow.get("headcount")).as("the copy has the same team").hasSize(2);
    }
}
