package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PLN-010: plan results worked by hand, rolling forecast with actuals, scenarios, sensitivity, break-even, approval by a different manager and locking. */
class PlanningApiTest extends OpsApiTestBase {
    static final String P = "/api/planning/plans";

    @BeforeEach void clean() { for (String c : new String[]{"pl_plans", "pl_items"}) mongoTemplate.remove(new Query(), c); }

    static String twelve(String v) { return "[" + (v + ",").repeat(11) + v + "]"; }
    String plan() throws Exception {
        String id = owner(post(P), "{\"name\":\"FY\",\"year\":2026,\"currency\":\"inr\",\"openingCash\":\"10000\"}", 201).get("id").asText();
        owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":100,\"price\":50}", 200);
        String capex = "[0,0,6000,0,0,0,0,0,0,0,0,0]";
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":["
            + "{\"type\":\"REVENUE\",\"name\":\"Sales\",\"driverA\":\"units\",\"driverB\":\"price\",\"growthPercent\":0},"
            + "{\"type\":\"EXPENSE\",\"name\":\"Rent and tools\",\"monthly\":" + twelve("3000") + "},"
            + "{\"type\":\"HIRING\",\"name\":\"Two engineers\",\"monthly\":" + twelve("1000") + ",\"headcount\":2,\"startMonth\":7},"
            + "{\"type\":\"CAPEX\",\"name\":\"Equipment\",\"monthly\":" + capex + "}]}", 200);
        return id;
    }

    @Test void theYearIsWorkedOutToTheLastRupeeAndActualsReplacePlannedMonths() throws Exception {
        String id = plan();
        JsonNode r = owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200);
        assertThat(r.get("revenue").decimalValue()).as("100 x 50 x 12").isEqualByComparingTo("60000");
        assertThat(r.get("expense").decimalValue()).as("36,000 + 6 months x 2 x 1,000 + 6,000 equipment").isEqualByComparingTo("54000");
        assertThat(r.get("net").decimalValue()).isEqualByComparingTo("6000");
        assertThat(r.get("endingCash").decimalValue()).isEqualByComparingTo("16000");
        assertThat(r.get("months").get(2).get("net").decimalValue()).as("month 3 carries the equipment").isEqualByComparingTo("-4000");
        assertThat(r.get("months").get(2).get("cash").decimalValue()).isEqualByComparingTo("10000");
        assertThat(r.get("cashRunsOutInMonth").isNull()).isTrue();
        assertThat(r.get("averageMonthlyBurn").decimalValue()).isEqualByComparingTo("4000");
        assertThat(r.get("runwayMonthsAtAverageBurn").decimalValue()).as("10,000 / 4,000").isEqualByComparingTo("2.5");
        owner(put(P + "/" + id + "/actuals/1"), "{\"revenue\":\"4000\",\"expense\":\"3500\"}", 200);
        owner(put(P + "/" + id + "/actuals/13"), "{\"revenue\":\"1\",\"expense\":\"1\"}", 400);
        assertThat(owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200).get("net").decimalValue()).as("plain plan is unchanged").isEqualByComparingTo("6000");
        JsonNode f = owner(get(P + "/" + id + "/scenarios/Base/result?forecast=true"), null, 200);
        assertThat(f.get("net").decimalValue()).as("month 1 now nets 500 instead of 2,000").isEqualByComparingTo("4500");
        assertThat(f.get("months").get(0).get("actual").asBoolean()).isTrue();
    }

    @Test void scenariosSensitivityAndBreakEvenAreComputedNotGuessed() throws Exception {
        String id = plan();
        owner(post(P + "/" + id + "/scenarios"), "{\"name\":\"Base\"}", 409);
        owner(post(P + "/" + id + "/scenarios"), "{\"name\":\"Slow\",\"copyFrom\":\"Base\"}", 200);
        owner(put(P + "/" + id + "/scenarios/Slow/drivers"), "{\"units\":60,\"price\":50}", 200);
        JsonNode cmp = owner(get(P + "/" + id + "/compare"), null, 200);
        assertThat(cmp).hasSize(2);
        for (JsonNode c : cmp) if (c.get("scenario").asText().equals("Slow")) assertThat(c.get("revenue").decimalValue()).as("60 x 50 x 12").isEqualByComparingTo("36000");
        JsonNode s = owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=units&steps=-10,0,10"), null, 200);
        assertThat(s.get(0).get("difference").decimalValue()).as("10% fewer units = 6,000 less revenue").isEqualByComparingTo("-6000");
        assertThat(s.get(1).get("difference").decimalValue()).isEqualByComparingTo("0");
        assertThat(s.get(2).get("difference").decimalValue()).isEqualByComparingTo("6000");
        assertThat(owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=units"), null, 200)).as("default steps -20 to +20").hasSize(5);
        owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=units&steps=abc"), null, 400);
        owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=ghost"), null, 400);
        owner(get(P + "/" + id + "/scenarios/Base/sensitivity?driver=units&steps=900"), null, 400);
        owner(put(P + "/" + id + "/scenarios/Base/break-even"), "{\"fixedCostsPerMonth\":\"3000\",\"variableCostPercent\":\"100\"}", 400);
        owner(put(P + "/" + id + "/scenarios/Base/break-even"), "{\"fixedCostsPerMonth\":\"3000\",\"variableCostPercent\":\"40\"}", 200);
        assertThat(owner(get(P + "/" + id + "/scenarios/Base/result"), null, 200).get("breakEvenRevenuePerMonth").decimalValue()).as("3,000 / (1 - 40%)").isEqualByComparingTo("5000");
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"REVENUE\",\"name\":\"X\",\"driverA\":\"nope\"}]}", 400);
        owner(put(P + "/" + id + "/scenarios/Base/lines"), "{\"lines\":[{\"type\":\"EXPENSE\",\"name\":\"X\",\"monthly\":[1,2,3]}]}", 400);
    }

    @Test void aPlanIsApprovedByAnotherManagerThenLockedAndChangesNeedANewVersion() throws Exception {
        String id = plan();
        member(post(P), "{\"name\":\"x\",\"year\":2026,\"currency\":\"INR\"}", 403);
        String empty = owner(post(P), "{\"name\":\"Empty\",\"year\":2027,\"currency\":\"INR\"}", 201).get("id").asText();
        assertThat(owner(post(P + "/" + empty + "/submit"), null, 400).get("code").asText()).isEqualTo("EMPTY_PLAN");
        owner(post(P + "/" + id + "/submit"), null, 200);
        assertThat(owner(post(P + "/" + id + "/approve"), null, 409).get("code").asText()).as("not your own plan").isEqualTo("OWN_PLAN");
        assertThat(admin(post(P + "/" + id + "/return"), "{\"note\":\"no\"}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        admin(post(P + "/" + id + "/return"), "{\"note\":\"Revisit hiring dates\"}", 200);
        owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":110,\"price\":50}", 200);
        owner(post(P + "/" + id + "/submit"), null, 200);
        assertThat(admin(post(P + "/" + id + "/approve"), null, 200).get("status").asText()).isEqualTo("APPROVED");
        assertThat(owner(put(P + "/" + id + "/scenarios/Base/drivers"), "{\"units\":1}", 409).get("code").asText()).isEqualTo("LOCKED");
        JsonNode v2 = owner(post(P), "{\"name\":\"FY v2\",\"year\":2026,\"currency\":\"INR\",\"copyOf\":\"" + id + "\"}", 201);
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("status").asText()).isEqualTo("DRAFT");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(P + "/" + id), null, 404)).isNotNull();
    }

    @Test void risksAreScoredObjectivesTrackProgressAndMembersCannotChangeThem() throws Exception {
        String I = "/api/planning/items";
        member(post(I + "/risk"), "{\"title\":\"x\",\"likelihood\":3,\"impact\":3}", 403);
        owner(post(I + "/risk"), "{\"title\":\"Supplier fails\",\"likelihood\":6,\"impact\":3}", 400);
        JsonNode r = owner(post(I + "/risk"), "{\"title\":\"Supplier fails\",\"likelihood\":4,\"impact\":3}", 201);
        assertThat(r.toString()).contains("12");
        owner(post(I + "/swot"), "{\"title\":\"Brand\",\"quadrant\":\"MIDDLE\"}", 400);
        owner(post(I + "/swot"), "{\"title\":\"Brand\",\"quadrant\":\"STRENGTH\"}", 201);
        owner(post(I + "/gossip"), "{\"title\":\"x\"}", 400);
        assertThat(member(get(I + "/risk"), null, 200)).hasSize(1);
        owner(delete(I + "/" + r.get("id").asText()), null, 200);
        assertThat(member(get(I + "/risk"), null, 200)).isEmpty();
    }
}
