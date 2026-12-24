package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** LCD-010: tenant-built apps: definition checks, safe formulas, rules, unique values, sandbox vs live, maker-checker publishing, versions and rollback, approval step, export/import and isolation. */
class LowCodeApiTest extends OpsApiTestBase {
    static final String L = "/api/lowcode";
    static final String DEF = "{\"objects\":[{\"key\":\"request\",\"label\":\"Request\",\"approval\":true,\"fields\":["
        + "{\"key\":\"title\",\"label\":\"Title\",\"type\":\"TEXT\",\"required\":true},"
        + "{\"key\":\"amount\",\"label\":\"Amount\",\"type\":\"NUMBER\",\"min\":0},"
        + "{\"key\":\"tax\",\"label\":\"Tax\",\"type\":\"FORMULA\",\"formula\":\"{amount} * 0.18\"},"
        + "{\"key\":\"code\",\"label\":\"Code\",\"type\":\"TEXT\",\"unique\":true},"
        + "{\"key\":\"kind\",\"label\":\"Kind\",\"type\":\"SELECT\",\"options\":[\"TRAVEL\",\"TOOLS\"]}],"
        + "\"rules\":[{\"expr\":\"{amount} <= 10000\",\"message\":\"Over the limit, split the request.\"}],"
        + "\"views\":[{\"name\":\"Big\",\"filters\":[{\"field\":\"amount\",\"op\":\"GT\",\"value\":\"1000\"}]}]}],"
        + "\"dashboards\":[{\"name\":\"Overview\",\"widgets\":[{\"type\":\"COUNT\",\"object\":\"request\",\"label\":\"Requests\"},{\"type\":\"SUM\",\"object\":\"request\",\"field\":\"amount\",\"label\":\"Total\"}]}]}";

    @BeforeEach void clean() { for (String c : new String[]{"lc_apps", "lc_versions", "lc_records", "lc_uniq", "lc_notifications"}) mongoTemplate.remove(new Query(), c); }

    String app() throws Exception { return owner(post(L + "/apps"), "{\"name\":\"Requests\"}", 201).get("id").asText(); }
    String live() throws Exception {
        String id = app();
        owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF + "}", 200);
        owner(post(L + "/apps/" + id + "/publish-request"), null, 200);
        admin(post(L + "/apps/" + id + "/publish-approve"), null, 200);
        return id;
    }

    @Test void definitionsAreCheckedBeforeTheyAreSavedAndOnlyManagersBuild() throws Exception {
        String id = app();
        member(post(L + "/apps"), "{\"name\":\"X\"}", 403);
        assertThat(code(owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":{\"objects\":[{\"key\":\"Bad Key\",\"label\":\"x\",\"fields\":[]}]}}", 400))).isEqualTo("INVALID_OBJECT");
        assertThat(code(owner(put(L + "/apps/" + id + "/draft"), DEF.isEmpty() ? null : "{\"definition\":" + DEF.replace("{amount} * 0.18", "{nothing} * 2") + "}", 400))).isEqualTo("INVALID_FORMULA");
        assertThat(code(owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF.replace("{amount} <= 10000", "system('rm -rf')") + "}", 400))).as("no code can be smuggled into a rule").isEqualTo("INVALID_EXPRESSION");
        assertThat(code(owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF.replace("\"options\":[\"TRAVEL\",\"TOOLS\"]", "\"options\":[]") + "}", 400))).isEqualTo("INVALID_FIELD");
        member(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF + "}", 403);
        owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF + "}", 200);
        assertThat(owner(post(L + "/try-expression"), "{\"expr\":\"1 + 2 * 3\"}", 200).toString()).contains("7");
    }

    @Test void publishingNeedsASecondManagerAndTheSandboxIsSeparateFromLive() throws Exception {
        String id = app();
        owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF + "}", 200);
        assertThat(code(owner(get(L + "/apps/" + id + "/records/request?env=LIVE"), null, 409))).as("nothing live yet").isEqualTo("NOT_PUBLISHED");
        owner(post(L + "/apps/" + id + "/records/request?env=SANDBOX"), "{\"title\":\"Try it\",\"amount\":\"100\"}", 201);
        member(get(L + "/apps/" + id + "/records/request?env=SANDBOX"), null, 403);
        assertThat(code(owner(post(L + "/apps/" + id + "/publish-approve"), null, 409))).isEqualTo("NO_REQUEST");
        owner(post(L + "/apps/" + id + "/publish-request"), null, 200);
        assertThat(code(owner(post(L + "/apps/" + id + "/publish-approve"), null, 409))).as("you can't approve your own publish").isEqualTo("OWN_REQUEST");
        admin(post(L + "/apps/" + id + "/publish-approve"), null, 200);
        assertThat(owner(get(L + "/apps/" + id + "/records/request?env=LIVE"), null, 200)).as("sandbox records don't leak into live").isEmpty();
        assertThat(owner(get(L + "/apps/" + id + "/records/request?env=SANDBOX"), null, 200)).hasSize(1);
        assertThat(owner(get(L + "/apps/" + id + "/versions"), null, 200)).hasSize(1);
    }

    @Test void recordsAreValidatedComputedAndUniqueAndRulesStopBadOnes() throws Exception {
        String id = live(); String R = L + "/apps/" + id + "/records/request";
        assertThat(code(member(post(R), "{\"amount\":\"5\"}", 400))).isEqualTo("REQUIRED");
        assertThat(code(member(post(R), "{\"title\":\"A\",\"amount\":\"abc\"}", 400))).isEqualTo("NOT_A_NUMBER");
        assertThat(code(member(post(R), "{\"title\":\"A\",\"amount\":\"-5\"}", 400))).as("minimum").isNotBlank();
        assertThat(code(member(post(R), "{\"title\":\"A\",\"kind\":\"CARS\"}", 400))).isEqualTo("NOT_AN_OPTION");
        JsonNode bad = member(post(R), "{\"title\":\"A\",\"amount\":\"20000\"}", 400);
        assertThat(code(bad)).isEqualTo("RULE_FAILED");
        assertThat(bad.get("message").asText()).isEqualTo("Over the limit, split the request.");
        JsonNode ok = member(post(R), "{\"title\":\"Laptop\",\"amount\":\"500\",\"code\":\"R-1\",\"kind\":\"TOOLS\"}", 201);
        assertThat(ok.get("data").get("tax").asText()).as("formula computed on the server").isEqualTo("90");
        assertThat(code(member(post(R), "{\"title\":\"Again\",\"amount\":\"1\",\"code\":\"R-1\"}", 409))).isEqualTo("DUPLICATE_VALUE");
        member(post(R), "{\"title\":\"Big one\",\"amount\":\"5000\"}", 201);
        assertThat(member(get(R + "?view=Big"), null, 200)).hasSize(1);
        assertThat(member(get(R + "?q=laptop"), null, 200)).hasSize(1);
        JsonNode dash = member(get(L + "/apps/" + id + "/dashboards/Overview"), null, 200);
        assertThat(dash.get(0).get("value").asInt()).isEqualTo(2);
        assertThat(dash.get(1).get("value").decimalValue()).isEqualByComparingTo("5500");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(R), null, 404)).isNotNull();
    }

    @Test void versionsRollBackAndTheApprovalStepNeedsAnotherManager() throws Exception {
        String id = live();
        owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + DEF.replace("\"Requests\"", "\"Requests\"").replace("{amount} <= 10000", "{amount} <= 50") + "}", 200);
        owner(post(L + "/apps/" + id + "/publish-request"), null, 200); admin(post(L + "/apps/" + id + "/publish-approve"), null, 200);
        assertThat(code(member(post(L + "/apps/" + id + "/records/request"), "{\"title\":\"A\",\"amount\":\"100\"}", 400))).as("v2 rule is live").isEqualTo("RULE_FAILED");
        assertThat(owner(post(L + "/apps/" + id + "/rollback/1"), null, 200).get("liveVersion").asInt()).isEqualTo(1);
        owner(post(L + "/apps/" + id + "/rollback/9"), null, 404);
        String rid = member(post(L + "/apps/" + id + "/records/request"), "{\"title\":\"A\",\"amount\":\"100\"}", 201).get("id").asText();
        String A = L + "/apps/" + id + "/record/" + rid;
        assertThat(member(post(A + "/submit"), null, 200).get("approvalStatus").asText()).isEqualTo("PENDING");
        member(post(A + "/approve"), null, 403);
        assertThat(member(put(A), "{\"title\":\"Changed\"}", 409).get("code").asText()).isEqualTo("LOCKED");
        assertThat(owner(post(A + "/approve"), null, 200).get("approvalStatus").asText()).isEqualTo("APPROVED");
        owner(delete(A), null, 409);
        JsonNode exp = owner(get(L + "/apps/" + id + "/export?which=draft"), null, 200);
        assertThat(exp.get("note").asText()).contains("Records are not included");
        owner(post(L + "/apps/import"), "{\"name\":\"Copy\",\"definition\":" + exp.get("definition") + "}", 201);
    }
}
