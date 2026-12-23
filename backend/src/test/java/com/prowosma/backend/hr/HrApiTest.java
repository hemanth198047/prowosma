package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR core through the HTTP API with an embedded database (no real MongoDB). */
class HrApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "workspace_configs"};
    static final String[] PERSONAL = {"dateOfBirth", "personalPhone", "address", "emergencyContactName", "emergencyContactPhone", "probationEndDate", "confirmedOn", "exitDate"};
    static final String[] RESTRICTED = {"nationalId", "exitReason"};

    @Autowired ObjectMapper om;
    int seq;

    @BeforeEach
    void reset() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); seq = 0; }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asMember(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }

    String hire(String first, String email, String extra) throws Exception {
        String body = "{\"firstName\":\"" + first + "\",\"lastName\":\"Test\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}";
        return owner(post(BASE + "/employees"), body, 201).get("id").asText();
    }
    String person() throws Exception { seq++; return hire("P" + seq, "p" + seq + "@corp.test", null); }
    String sensitive() { return "\"dateOfBirth\":\"1990-04-02\",\"personalPhone\":\"+91 98765 43210\",\"address\":\"12 Hidden Lane\",\"emergencyContactName\":\"Spouse\",\"emergencyContactPhone\":\"+91 11111 22222\",\"nationalId\":\"SECRET-ID-777\""; }
    void assertNoKeys(String body, String... keys) { for (String k : keys) assertThat(body).as("response must not carry " + k).doesNotContain("\"" + k + "\""); }

    @Test void numbersAreSequentialAndDuplicateEmailsAreRefused() throws Exception {
        JsonNode a = owner(post(BASE + "/employees"), "{\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"workEmail\":\"Asha@Corp.test\",\"joinDate\":\"2026-01-05\"}", 201);
        assertThat(a.get("employeeNumber").asText()).isEqualTo("EMP-0001");
        assertThat(a.get("workEmail").asText()).isEqualTo("asha@corp.test");
        assertThat(person()).isNotNull();
        assertThat(owner(get(BASE + "/employees"), null, 200).get("total").asInt()).isEqualTo(2);
        assertThat(raw(call(post(BASE + "/employees"), ownerToken(), workspaceId, "{\"firstName\":\"X\",\"lastName\":\"Y\",\"workEmail\":\"asha@corp.test\",\"joinDate\":\"2026-01-05\"}"))).contains("EMAIL_TAKEN");
        owner(post(BASE + "/employees"), "{\"firstName\":\"X\",\"lastName\":\"Y\",\"workEmail\":\"not-an-email\",\"joinDate\":\"2026-01-05\"}", 400);
        owner(post(BASE + "/employees"), "{\"firstName\":\"X\",\"lastName\":\"Y\",\"workEmail\":\"x@corp.test\",\"joinDate\":\"05/01/2026\"}", 400);
    }

    @Test void simultaneousHiresGetDistinctNumbers() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<String>> fs = new ArrayList<>();
        AtomicInteger n = new AtomicInteger();
        for (int i = 0; i < 16; i++) fs.add(pool.submit(() -> {
            int k = n.incrementAndGet();
            MvcResult r = call(post(BASE + "/employees"), ownerToken(), workspaceId, "{\"firstName\":\"C\",\"lastName\":\"" + k + "\",\"workEmail\":\"c" + k + "@corp.test\",\"joinDate\":\"2026-01-05\"}");
            assertThat(status(r)).as(raw(r)).isEqualTo(201);
            return json(r).get("employeeNumber").asText();
        }));
        Set<String> nums = new HashSet<>();
        for (Future<String> f : fs) nums.add(f.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(nums).hasSize(16);
    }

    @Test void whatEachViewerSeesIsDecidedByTheirRelationshipToThePerson() throws Exception {
        String boss = hire("Boss", memberEmail, null);                     // the signed-in member is this employee
        String report = hire("Report", "report@corp.test", sensitive() + ",\"managerId\":\"" + boss + "\"");
        String stranger = hire("Stranger", "stranger@corp.test", sensitive());

        // HR (the workspace owner) sees everything
        String adminView = raw(call(get(BASE + "/employees/" + stranger), ownerToken(), workspaceId, null));
        assertThat(adminView).contains("SECRET-ID-777").contains("1990-04-02");

        // a manager sees the personal tier of someone below them, never the restricted tier
        String mgr = raw(asMember(get(BASE + "/employees/" + report), null));
        assertThat(mgr).contains("1990-04-02").contains("12 Hidden Lane");
        assertNoKeys(mgr, RESTRICTED);
        assertThat(mgr).doesNotContain("SECRET-ID-777");

        // a colleague who isn't above the person sees only the directory tier: the keys are absent, not null
        String peer = raw(asMember(get(BASE + "/employees/" + stranger), null));
        assertNoKeys(peer, PERSONAL); assertNoKeys(peer, RESTRICTED);
        assertThat(peer).doesNotContain("Hidden Lane").doesNotContain("1990-04-02").doesNotContain("98765");

        // the list and the org chart never carry more than the directory tier, even for HR
        String list = raw(call(get(BASE + "/employees"), ownerToken(), workspaceId, null));
        assertNoKeys(list, PERSONAL); assertNoKeys(list, RESTRICTED);
        String chart = raw(call(get(BASE + "/org-chart"), ownerToken(), workspaceId, null));
        assertNoKeys(chart, PERSONAL); assertNoKeys(chart, RESTRICTED); assertNoKeys(chart, "workEmail");
        assertThat(chart).doesNotContain("98765");

        // own record: full
        String mine = raw(asMember(get(BASE + "/me"), null));
        assertThat(mine).contains("\"employeeNumber\"");
        // history is for HR, the person and managers above them, not for peers
        assertThat(status(asMember(get(BASE + "/employees/" + stranger + "/history"), null))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/employees/" + report + "/history"), null))).isEqualTo(200);
    }

    @Test void historyNeverContainsThePersonalValuesThatChanged() throws Exception {
        String id = hire("Hist", "hist@corp.test", null);
        owner(put(BASE + "/employees/" + id), "{" + sensitive() + "}", 200);
        String hist = raw(call(get(BASE + "/employees/" + id + "/history"), ownerToken(), workspaceId, null));
        assertThat(hist).contains("PROFILE_UPDATED").contains("nationalId").doesNotContain("SECRET-ID-777").doesNotContain("Hidden Lane").doesNotContain("1990-04-02");
    }

    @Test void anEmployeeCanEditOnlyTheirOwnContactDetails() throws Exception {
        String me = hire("Me", memberEmail, null);
        String other = person();
        assertThat(status(asMember(put(BASE + "/employees/" + me), "{\"address\":\"New Street 1\",\"personalPhone\":\"+91 99999 00000\"}"))).isEqualTo(200);
        assertThat(raw(call(get(BASE + "/employees/" + me), ownerToken(), workspaceId, null))).contains("New Street 1");
        assertThat(status(asMember(put(BASE + "/employees/" + me), "{\"managerId\":\"" + other + "\"}"))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/employees/" + me), "{\"nationalId\":\"X1\"}"))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/employees/" + other), "{\"address\":\"hack\"}"))).isEqualTo(404);
        assertThat(status(asMember(post(BASE + "/employees"), "{\"firstName\":\"A\",\"lastName\":\"B\",\"workEmail\":\"ab@corp.test\",\"joinDate\":\"2026-01-05\"}"))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/departments"), "{\"name\":\"Hax\"}"))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/employees/" + other + "/terminate"), "{\"exitDate\":\"2026-02-01\"}"))).isEqualTo(403);
    }

    @Test void aMemberWhoIsGrantedHrAdminCanManageButOutsidersCannotEvenRead() throws Exception {
        String other = person();
        assertThat(status(asMember(put(BASE + "/employees/" + other), "{\"location\":\"Pune\"}"))).isEqualTo(404);
        owner(put(BASE + "/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(put(BASE + "/employees/" + other), "{\"location\":\"Pune\"}"))).isEqualTo(200);
        owner(put(BASE + "/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}", 200);
        assertThat(status(asMember(put(BASE + "/employees/" + other), "{\"location\":\"Pune\"}"))).isEqualTo(404);
        owner(put(BASE + "/admins"), "{\"email\":\"nobody@nowhere.test\",\"admin\":true}", 400);
        // someone from another workspace is not a member here
        assertThat(status(call(get(BASE + "/employees"), otherOwnerToken(), workspaceId, null))).isEqualTo(403);
    }

    @Test void workspacesAreIsolated() throws Exception {
        String mine = person();
        String dep = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        assertThat(status(call(get(BASE + "/employees/" + mine), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(put(BASE + "/employees/" + mine), otherOwnerToken(), otherWorkspaceId, "{\"location\":\"x\"}"))).isEqualTo(404);
        assertThat(status(call(put(BASE + "/departments/" + dep), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"Hijack\"}"))).isEqualTo(404);
        assertThat(json(call(get(BASE + "/employees"), otherOwnerToken(), otherWorkspaceId, null)).get("total").asInt()).isZero();
        // a manager from the other workspace can't be used
        String foreign = json(call(post(BASE + "/employees"), otherOwnerToken(), otherWorkspaceId, "{\"firstName\":\"F\",\"lastName\":\"G\",\"workEmail\":\"f@other.test\",\"joinDate\":\"2026-01-05\"}")).get("id").asText();
        owner(put(BASE + "/employees/" + mine), "{\"managerId\":\"" + foreign + "\"}", 400);
        // the same email and the same department name can exist in both workspaces
        assertThat(status(call(post(BASE + "/departments"), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"Eng\"}"))).isEqualTo(201);
    }

    @Test void reportingLinesCannotLoop() throws Exception {
        String a = person(), b = person(), c = person();
        owner(put(BASE + "/employees/" + a), "{\"managerId\":\"" + a + "\"}", 400);
        owner(put(BASE + "/employees/" + b), "{\"managerId\":\"" + a + "\"}", 200);
        owner(put(BASE + "/employees/" + c), "{\"managerId\":\"" + b + "\"}", 200);
        assertThat(raw(call(put(BASE + "/employees/" + a), ownerToken(), workspaceId, "{\"managerId\":\"" + c + "\"}"))).contains("REPORTING_LOOP");
        assertThat(raw(call(put(BASE + "/employees/" + a), ownerToken(), workspaceId, "{\"managerId\":\"" + b + "\"}"))).contains("REPORTING_LOOP");
        owner(put(BASE + "/employees/" + c), "{\"managerId\":null}", 200);
    }

    @Test void simultaneousOppositeManagerChangesCannotCreateALoop() throws Exception {
        for (int round = 0; round < 3; round++) {
            String x = person(), y = person();
            ExecutorService pool = Executors.newFixedThreadPool(8);
            List<Future<Integer>> fs = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final boolean xy = i % 2 == 0;
                fs.add(pool.submit(() -> status(call(put(BASE + "/employees/" + (xy ? x : y)), ownerToken(), workspaceId, "{\"managerId\":\"" + (xy ? y : x) + "\"}"))));
            }
            int ok = 0;
            for (Future<Integer> f : fs) { int s = f.get(60, TimeUnit.SECONDS); assertThat(s).isIn(200, 400, 409); if (s == 200) ok++; }
            pool.shutdown();
            assertThat(ok).isGreaterThanOrEqualTo(1);
            String mx = json(call(get(BASE + "/employees/" + x), ownerToken(), workspaceId, null)).get("managerId").asText("");
            String my = json(call(get(BASE + "/employees/" + y), ownerToken(), workspaceId, null)).get("managerId").asText("");
            assertThat(mx.equals(y) && my.equals(x)).as("x and y must never manage each other").isFalse();
        }
    }

    @Test void leavingNeedsAnExitDateAndReassignedReportsAndLocksTheRecord() throws Exception {
        String boss = person(), rep = person();
        owner(put(BASE + "/employees/" + rep), "{\"managerId\":\"" + boss + "\"}", 200);
        owner(post(BASE + "/employees/" + boss + "/terminate"), "{}", 400);
        assertThat(raw(call(post(BASE + "/employees/" + boss + "/terminate"), ownerToken(), workspaceId, "{\"exitDate\":\"2026-06-30\",\"reason\":\"Resigned\"}"))).contains("REPORTS_EXIST");
        owner(put(BASE + "/employees/" + rep), "{\"managerId\":null}", 200);
        JsonNode gone = owner(post(BASE + "/employees/" + boss + "/terminate"), "{\"exitDate\":\"2026-06-30\",\"reason\":\"Resigned\"}", 200);
        assertThat(gone.get("status").asText()).isEqualTo("TERMINATED");
        owner(post(BASE + "/employees/" + boss + "/terminate"), "{\"exitDate\":\"2026-07-01\"}", 409);
        owner(put(BASE + "/employees/" + boss), "{\"location\":\"x\"}", 409);
        owner(put(BASE + "/employees/" + rep), "{\"managerId\":\"" + boss + "\"}", 400);          // a leaver can't be a manager
        assertThat(owner(get(BASE + "/employees"), null, 200).get("total").asInt()).isEqualTo(1);   // leavers are hidden by default
        assertThat(owner(get(BASE + "/employees?status=TERMINATED"), null, 200).get("total").asInt()).isEqualTo(1);
        assertThat(owner(get(BASE + "/org-chart"), null, 200).get("nodes").size()).isEqualTo(1);
        owner(post(BASE + "/employees/" + person() + "/terminate"), "{\"exitDate\":\"2025-01-01\"}", 400);     // before the join date
        List<String> types = new ArrayList<>();
        for (JsonNode e : owner(get(BASE + "/employees/" + boss + "/history"), null, 200)) types.add(e.get("type").asText());
        assertThat(types).containsExactly("JOINED", "TERMINATED");
    }

    @Test void probationEndsOnlyThroughConfirmAndOnlyOnce() throws Exception {
        String id = hire("Prob", "prob@corp.test", "\"probationEndDate\":\"2026-07-05\"");
        assertThat(owner(get(BASE + "/employees/" + id), null, 200).get("status").asText()).isEqualTo("PROBATION");
        owner(put(BASE + "/employees/" + id), "{\"status\":\"ACTIVE\"}", 400);
        owner(post(BASE + "/employees/" + id + "/confirm"), "{\"date\":\"2025-01-01\"}", 400);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> status(call(post(BASE + "/employees/" + id + "/confirm"), ownerToken(), workspaceId, "{\"date\":\"2026-07-05\"}"))));
        int ok = 0; for (Future<Integer> f : fs) if (f.get(60, TimeUnit.SECONDS) == 200) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        long confirmed = 0; for (JsonNode e : owner(get(BASE + "/employees/" + id + "/history"), null, 200)) if ("CONFIRMED".equals(e.get("type").asText())) confirmed++;
        assertThat(confirmed).isEqualTo(1);
    }

    @Test void departmentsAndDesignationsGuardTheirUse() throws Exception {
        String eng = owner(post(BASE + "/departments"), "{\"name\":\"Engineering\"}", 201).get("id").asText();
        owner(post(BASE + "/departments"), "{\"name\":\"Engineering\"}", 409);
        String sub = owner(post(BASE + "/departments"), "{\"name\":\"Platform\",\"parentId\":\"" + eng + "\"}", 201).get("id").asText();
        owner(put(BASE + "/departments/" + eng), "{\"parentId\":\"" + sub + "\"}", 400);       // would loop
        owner(put(BASE + "/departments/" + eng), "{\"parentId\":\"" + eng + "\"}", 400);
        String des = owner(post(BASE + "/designations"), "{\"title\":\"Engineer\",\"grade\":\"L3\"}", 201).get("id").asText();
        owner(post(BASE + "/designations"), "{\"title\":\"Engineer\"}", 409);
        String p = hire("Dev", "dev@corp.test", "\"departmentId\":\"" + sub + "\",\"designationId\":\"" + des + "\"");
        owner(put(BASE + "/departments/" + sub), "{\"active\":false}", 409);
        owner(put(BASE + "/designations/" + des), "{\"active\":false}", 409);
        owner(put(BASE + "/employees/" + p), "{\"departmentId\":\"" + eng + "\"}", 200);
        owner(put(BASE + "/departments/" + sub), "{\"active\":false}", 200);
        owner(put(BASE + "/employees/" + p), "{\"departmentId\":\"" + sub + "\"}", 400);     // inactive
        owner(post(BASE + "/employees"), "{\"firstName\":\"N\",\"lastName\":\"M\",\"workEmail\":\"nm@corp.test\",\"joinDate\":\"2026-01-05\",\"departmentId\":\"nope\"}", 400);
        // department head must be a current employee; a head can't leave
        owner(put(BASE + "/departments/" + eng), "{\"headEmployeeId\":\"" + p + "\"}", 200);
        assertThat(raw(call(post(BASE + "/employees/" + p + "/terminate"), ownerToken(), workspaceId, "{\"exitDate\":\"2026-08-01\"}"))).contains("HEADS_DEPARTMENT");
        List<String> types = new ArrayList<>();
        for (JsonNode e : owner(get(BASE + "/employees/" + p + "/history"), null, 200)) types.add(e.get("type").asText());
        assertThat(types).containsExactly("JOINED", "DEPARTMENT_CHANGED");
    }

    @Test void searchFiltersAndPagingWork() throws Exception {
        String dep = owner(post(BASE + "/departments"), "{\"name\":\"Sales\"}", 201).get("id").asText();
        for (int i = 0; i < 7; i++) hire("Name" + i, "n" + i + "@corp.test", i < 3 ? "\"departmentId\":\"" + dep + "\"" : null);
        assertThat(owner(get(BASE + "/employees?departmentId=" + dep), null, 200).get("total").asInt()).isEqualTo(3);
        JsonNode page = owner(get(BASE + "/employees?size=5&page=1"), null, 200);
        assertThat(page.get("items").size()).isEqualTo(2); assertThat(page.get("total").asInt()).isEqualTo(7);
        assertThat(owner(get(BASE + "/employees?q=name3"), null, 200).get("total").asInt()).isEqualTo(1);
        assertThat(owner(get(BASE + "/employees?q=.*"), null, 200).get("total").asInt()).isZero();    // a regex is searched as plain text
        assertThat(owner(get(BASE + "/employees?size=100000"), null, 200).get("size").asInt()).isEqualTo(100);
    }

    @Test void theModuleCanBeTurnedOffPerWorkspace() throws Exception {
        assertThat(owner(get(BASE + "/status"), null, 200).get("enabled").asBoolean()).isTrue();
        owner(post("/api/admin/features"), "{\"key\":\"hr\",\"enabled\":false}", 200);
        assertThat(owner(get(BASE + "/status"), null, 200).get("enabled").asBoolean()).isFalse();
        MvcResult r = call(get(BASE + "/employees"), ownerToken(), workspaceId, null);
        assertThat(status(r)).isEqualTo(404); assertThat(raw(r)).contains("FEATURE_DISABLED");
    }

    @Test void aPolicyCanBeAimedAtOneDesignation_andOnlyTheirAcknowledgmentsAreAsked() throws Exception {
        JsonNode des = owner(post(BASE + "/designations"), "{\"title\":\"Editor\"}", 201);
        hire("Ed", "ed@corp.test", "\"designationId\":\"" + des.get("id").asText() + "\"");
        person(); person();
        JsonNode p = owner(post(BASE + "/announcements"), "{\"kind\":\"POLICY\",\"title\":\"Footage handling\",\"body\":\"Back up every shoot.\",\"scope\":\"DESIGNATION\",\"scopeValue\":\"" + des.get("id").asText() + "\"}", 201);
        JsonNode st = owner(get(BASE + "/announcements/" + p.get("id").asText() + "/acknowledgments"), null, 200);
        assertThat(st.get("audience").asLong()).isEqualTo(1);
        owner(post(BASE + "/announcements"), "{\"kind\":\"POLICY\",\"title\":\"x\",\"body\":\"y\",\"scope\":\"DESIGNATION\"}", 400);   // needs a value
    }
}
