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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Onboarding and offboarding checklists through the HTTP API with an embedded database (no real MongoDB). */
class HrChecklistApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_checklist_templates", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, report, tpl;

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
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }
    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
        tpl = owner(post(BASE + "/checklist-templates"), template("Standard onboarding", "ONBOARDING"), 201).get("id").asText();
    }
    String template(String name, String kind) {
        return "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"items\":[{\"title\":\"Create accounts\",\"assignee\":\"HR\",\"dueAfterDays\":1},{\"title\":\"Meet the team\",\"assignee\":\"MANAGER\",\"dueAfterDays\":3},{\"title\":\"Sign policies\",\"assignee\":\"EMPLOYEE\",\"dueAfterDays\":7}]}";
    }
    JsonNode start(String emp) throws Exception { return owner(post(BASE + "/employees/" + emp + "/checklists"), "{\"templateId\":\"" + tpl + "\",\"startDate\":\"2027-02-01\"}", 201); }
    String taskId(JsonNode checklist, String assignee) { for (JsonNode t : checklist.get("tasks")) if (assignee.equals(t.get("assignee").asText())) return t.get("id").asText(); throw new AssertionError(assignee); }
    int doTask(String id, boolean member) throws Exception { return status(member ? asMember(post(BASE + "/tasks/" + id + "/complete"), "{}") : call(post(BASE + "/tasks/" + id + "/complete"), ownerToken(), workspaceId, "{}")); }

    @Test void templatesAreValidatedAndAdminOnly() throws Exception {
        owner(post(BASE + "/checklist-templates"), template("Standard onboarding", "ONBOARDING"), 409);
        owner(post(BASE + "/checklist-templates"), "{\"name\":\"X\",\"kind\":\"ONBOARDING\",\"items\":[]}", 400);
        owner(post(BASE + "/checklist-templates"), "{\"name\":\"X\",\"kind\":\"ONBOARDING\",\"items\":[{\"title\":\"a\",\"assignee\":\"BOSS\"}]}", 400);
        owner(post(BASE + "/checklist-templates"), "{\"name\":\"X\",\"kind\":\"ONBOARDING\",\"items\":[{\"title\":\"a\",\"assignee\":\"HR\",\"dueAfterDays\":-1}]}", 400);
        owner(post(BASE + "/checklist-templates"), "{\"name\":\"X\",\"kind\":\"WEDDING\",\"items\":[{\"title\":\"a\",\"assignee\":\"HR\"}]}", 400);
        owner(put(BASE + "/checklist-templates/" + tpl), "{\"kind\":\"OFFBOARDING\"}", 400);
        assertThat(status(asMember(post(BASE + "/checklist-templates"), template("Mine", "ONBOARDING")))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/employees/" + me + "/checklists"), "{\"templateId\":\"" + tpl + "\"}"))).isEqualTo(403);
    }

    @Test void startingCopiesTheTasksWithDueDatesAndOnlyOncePerTemplate() throws Exception {
        JsonNode cl = start(report);
        assertThat(cl.get("total").asInt()).isEqualTo(3);
        assertThat(cl.get("tasks").get(0).get("dueDate").asText()).isEqualTo("2027-02-02");
        assertThat(cl.get("tasks").get(2).get("dueDate").asText()).isEqualTo("2027-02-08");
        assertThat(raw(call(post(BASE + "/employees/" + report + "/checklists"), ownerToken(), workspaceId, "{\"templateId\":\"" + tpl + "\"}"))).contains("ALREADY_STARTED");
        owner(put(BASE + "/checklist-templates/" + tpl), "{\"items\":[{\"title\":\"Only this\",\"assignee\":\"HR\"}]}", 200);
        assertThat(owner(get(BASE + "/employees/" + report + "/checklists"), null, 200).get(0).get("total").asInt()).as("started checklists don't change").isEqualTo(3);
        assertThat(raw(call(get(BASE + "/employees/" + report + "/history"), ownerToken(), workspaceId, null))).contains("ONBOARDING_STARTED");
        owner(post(BASE + "/employees/" + report + "/checklists"), "{\"templateId\":\"nope\"}", 400);
    }

    @Test void eachTaskCanBeDoneOnlyByItsOwner() throws Exception {
        JsonNode cl = start(me);
        assertThat(doTask(taskId(cl, "HR"), true)).isEqualTo(403);
        assertThat(doTask(taskId(cl, "MANAGER"), true)).as("not your own manager task").isEqualTo(403);
        assertThat(doTask(taskId(cl, "EMPLOYEE"), true)).isEqualTo(200);
        assertThat(doTask(taskId(cl, "EMPLOYEE"), true)).isEqualTo(409);
        assertThat(doTask(taskId(cl, "HR"), false)).isEqualTo(200);        // HR may do any
        assertThat(doTask(taskId(cl, "MANAGER"), false)).isEqualTo(200);
        JsonNode done = owner(get(BASE + "/employees/" + me + "/checklists"), null, 200).get(0);
        assertThat(done.get("status").asText()).isEqualTo("COMPLETE");
        owner(post(BASE + "/tasks/" + taskId(cl, "HR") + "/reopen"), null, 200);
        assertThat(owner(get(BASE + "/employees/" + me + "/checklists"), null, 200).get(0).get("status").asText()).isEqualTo("OPEN");
        assertThat(status(asMember(post(BASE + "/tasks/" + taskId(cl, "HR") + "/reopen"), null))).isEqualTo(403);
    }

    @Test void aManagerDoesTheirTasksAndSeesThemInMyTasks() throws Exception {
        JsonNode cl = start(report);
        assertThat(doTask(taskId(cl, "MANAGER"), true)).isEqualTo(200);
        assertThat(doTask(taskId(cl, "EMPLOYEE"), true)).as("that is the employee's own task").isEqualTo(403);
        assertThat(doTask(taskId(cl, "HR"), true)).isEqualTo(403);
        start(me);
        String mine = raw(asMember(get(BASE + "/tasks"), null));
        assertThat(mine).contains("Sign policies").doesNotContain("Create accounts");        // my own employee task; nothing HR-owned
        assertThat(om.readTree(mine).size()).isEqualTo(1);                                    // the report's manager task is already done, and my own manager task is not mine to do
        assertThat(raw(call(get(BASE + "/tasks"), ownerToken(), workspaceId, null))).contains("Create accounts");
    }

    @Test void peersCannotSeeOrCompleteSomeoneElsesChecklist() throws Exception {
        String stranger = hire("Stranger", "stranger@corp.test", null);
        JsonNode cl = start(stranger);
        assertThat(status(asMember(get(BASE + "/employees/" + stranger + "/checklists"), null))).isEqualTo(404);
        assertThat(doTask(taskId(cl, "EMPLOYEE"), true)).isEqualTo(404);
        assertThat(status(call(get(BASE + "/employees/" + stranger + "/checklists"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(BASE + "/checklist-templates"), otherOwnerToken(), otherWorkspaceId, null)).size()).isZero();
    }

    @Test void simultaneousCompletionsSucceedOnce() throws Exception {
        String id = taskId(start(me), "EMPLOYEE");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> doTask(id, true)));
        int ok = 0; for (Future<Integer> f : fs) if (f.get(60, TimeUnit.SECONDS) == 200) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
    }

    @Test void cancellingStopsTheTasksAndLeaversGetOffboardingOnly() throws Exception {
        JsonNode cl = start(report);
        owner(post(BASE + "/checklists/" + cl.get("id").asText() + "/cancel"), null, 200);
        owner(post(BASE + "/checklists/" + cl.get("id").asText() + "/cancel"), null, 409);
        assertThat(doTask(taskId(cl, "MANAGER"), true)).isEqualTo(409);
        assertThat(raw(call(get(BASE + "/tasks"), ownerToken(), workspaceId, null))).doesNotContain("Meet the team");
        owner(post(BASE + "/employees/" + report + "/terminate"), "{\"exitDate\":\"2027-03-01\"}", 200);
        String off = owner(post(BASE + "/checklist-templates"), template("Exit", "OFFBOARDING"), 201).get("id").asText();
        owner(post(BASE + "/employees/" + report + "/checklists"), "{\"templateId\":\"" + off + "\"}", 201);
        owner(post(BASE + "/employees/" + report + "/checklists"), "{\"templateId\":\"" + tpl + "\"}", 409);
        owner(put(BASE + "/checklist-templates/" + off), "{\"active\":false}", 200);
        owner(post(BASE + "/employees/" + me + "/checklists"), "{\"templateId\":\"" + off + "\"}", 400);
    }

    @Test void recordingAnExitCanStartTheClearanceChecklistAndAFailureDoesNotUndoTheExit() throws Exception {
        String off = owner(post(BASE + "/checklist-templates"), template("Standard exit", "OFFBOARDING"), 201).get("id").asText();
        JsonNode done = owner(post(BASE + "/employees/" + report + "/terminate"), "{\"exitDate\":\"2027-03-01\",\"offboardingTemplateId\":\"" + off + "\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("TERMINATED");
        assertThat(done.get("checklist").get("kind").asText()).isEqualTo("OFFBOARDING");
        assertThat(done.get("checklist").get("startDate").asText()).isEqualTo("2027-03-01");
        assertThat(owner(get(BASE + "/employees/" + report + "/checklists"), null, 200)).hasSize(1);
        // an unknown template: the exit stands, and the reason is reported
        String other = hire("Other", "other@corp.test", null);
        JsonNode bad = owner(post(BASE + "/employees/" + other + "/terminate"), "{\"exitDate\":\"2027-03-01\",\"offboardingTemplateId\":\"nope\"}", 200);
        assertThat(bad.get("status").asText()).isEqualTo("TERMINATED");
        assertThat(bad.has("checklist")).isFalse();
        assertThat(bad.get("checklistError").asText()).contains("template");
        // an onboarding template is refused for a leaver, the exit still stands
        String third = hire("Third", "third@corp.test", null);
        JsonNode wrong = owner(post(BASE + "/employees/" + third + "/terminate"), "{\"exitDate\":\"2027-03-01\",\"offboardingTemplateId\":\"" + tpl + "\"}", 200);
        assertThat(wrong.get("status").asText()).isEqualTo("TERMINATED");
        assertThat(wrong.has("checklistError")).isTrue();
    }
}
