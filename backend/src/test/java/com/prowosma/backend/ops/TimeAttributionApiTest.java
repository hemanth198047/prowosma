package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** TIM-010: old time entries with no person are kept, mapped only by an administrator from stated evidence, and never billed, costed or counted for anyone until then. */
class TimeAttributionApiTest extends OpsApiTestBase {
    @Autowired com.prowosma.backend.repository.WorkspaceConfigRepository configs;
    @Autowired com.prowosma.backend.repository.AccessProfileRepository profiles;
    static final String T = "/api/timeplan", U = T + "/unassigned";
    static final String OWNER = "owner@test.com", MEMBER = "member@test.com";

    @BeforeEach void clean() {
        for (String c : new String[]{"time_policy", "time_rates", "time_attributions", "time_invoice_locks", "sch_sheets", "invoices", "projects", "counters", "ops_audit"}) mongoTemplate.remove(new Query(), c);
        mongoTemplate.getCollection("tasks").deleteMany(new Document());
        mongoTemplate.getCollection("projects").insertOne(new Document("_id", "p1").append("organizationId", workspaceId).append("name", "Alpha"));
    }
    static Date at(LocalDateTime t) { return TimePlanApiTest.at(t); }
    Document entry(String who, int minutes, boolean billable, LocalDateTime when) {
        Document d = new Document("_id", java.util.UUID.randomUUID().toString()).append("minutes", minutes).append("billable", billable).append("hourlyRate", 0.0).append("loggedAt", at(when));
        if (who != null) d.append("loggedBy", who); return d;
    }
    String task(String id, String project, Document... logs) {
        mongoTemplate.getCollection("tasks").insertOne(new Document("_id", id).append("organizationId", workspaceId).append("projectId", project).append("title", "Task " + id).append("status", "TODO").append("timeLogs", List.of(logs)));
        return id;
    }
    String logId(String taskId, int i) { return ((Document) ((List<?>) mongoTemplate.getCollection("tasks").find(new Document("_id", taskId)).first().get("timeLogs")).get(i)).getString("_id"); }
    String map(String taskId, String logId, String email, String type, String evidence) { return "{\"taskId\":\"" + taskId + "\",\"logId\":\"" + logId + "\",\"email\":\"" + email + "\",\"evidenceType\":\"" + type + "\",\"evidence\":\"" + evidence + "\"}"; }
    String batch(String... rows) { return "{\"reason\":\"Cleaning up 2025 entries\",\"mappings\":[" + String.join(",", rows) + "]}"; }
    LocalDateTime old() { return LocalDateTime.of(2025, 11, 12, 10, 0); }

    @Test void oldEntriesAreKeptApartWithTheirOwnTotalsAndOnlyAdministratorsSeeThem() throws Exception {
        task("t1", "p1", entry(null, 90, true, old()), entry(MEMBER, 30, true, LocalDateTime.now().minusHours(1)), entry("", 10, false, old()));
        JsonNode l = owner(get(U), null, 200);
        assertThat(l.get("count").asInt()).isEqualTo(2); assertThat(l.get("minutes").asInt()).isEqualTo(100); assertThat(l.get("billableMinutes").asInt()).isEqualTo(90);
        assertThat(l.get("entries").get(0).get("state").asText()).isEqualTo("UNASSIGNED_HISTORICAL");
        assertThat(l.get("byMonth").get(0).get("month").asText()).isEqualTo("2025-11");
        member(get(U), null, 403); member(get(U + "/report"), null, 403); member(post(U + "/preview"), batch(), 403);
        assertThat(outsider(get(U), null, 200).get("count").asInt()).as("another workspace sees none of it").isZero();
        assertThat(owner(get(U + "/report"), null, 200).get("byProject").get(0).get("minutes").asInt()).isEqualTo(100);
    }

    @Test void unassignedTimeIsNeverBilledCostedOrCountedForAnyone() throws Exception {
        owner(put(T + "/rates/" + MEMBER), "{\"billingRate\":100,\"costRate\":40}", 200);
        task("t1", "p1", entry(null, 600, true, LocalDateTime.now().minusDays(1)), entry(MEMBER, 60, true, LocalDateTime.now().minusDays(1)));
        JsonNode inv = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\",\"hourlyRate\":50}", 200);
        assertThat(inv.get("total").decimalValue()).as("only the 60 minutes of the person; the unassigned 600 are left out").isEqualByComparingTo("100.00");
        assertThat(mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().getList("timeLogs", Document.class).stream().filter(d -> d.get("invoiceId") != null).count()).isEqualTo(1);
        // nothing else billable: the refusal names the old minutes
        assertThat(call(post("/api/time/invoices/generate"), ownerToken(), workspaceId, "{\"projectId\":\"p1\",\"hourlyRate\":50}").getResponse().getContentAsString()).contains("600 minutes of old time have no person");
        JsonNode c = owner(get(T + "/costing?projectId=p1"), null, 200).get(0);
        assertThat(c.get("minutes").asInt()).isEqualTo(60); assertThat(c.get("unassignedHistoricalMinutes").asInt()).isEqualTo(600);
        JsonNode m = owner(get(T + "/month?month=" + java.time.YearMonth.from(LocalDateTime.now().minusDays(1))), null, 200);
        assertThat(m.get("totalMinutes").asInt()).isEqualTo(60); assertThat(m.get("unassignedHistoricalMinutes").asInt()).isEqualTo(600);
        JsonNode rep = owner(get("/api/time/report"), null, 200);
        assertThat(rep.get("unassignedHistoricalMinutes").asInt()).isEqualTo(600);
    }

    @Test void theyCannotBeCorrectedOrDeletedOnlyMapped() throws Exception {
        task("t1", "p1", entry(null, 45, true, old())); String lid = logId("t1", 0);
        assertThat(owner(put(T + "/tasks/t1/logs/" + lid), "{\"minutes\":50,\"reason\":\"fix\"}", 409).get("code").asText()).isEqualTo("UNASSIGNED_HISTORICAL");
        assertThat(call(delete("/api/tasks/t1/time/" + lid), ownerToken(), workspaceId, null).getResponse().getStatus()).isIn(404, 409, 405);
        assertThat(mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().getList("timeLogs", Document.class)).hasSize(1);
    }

    @Test void previewChecksEveryRowAndChangesNothing() throws Exception {
        task("t1", "p1", entry(null, 30, true, old()), entry(MEMBER, 20, true, old()), entry(null, 10, true, old()), entry(null, 5, true, old()), entry(null, 7, true, old()));
        String a = logId("t1", 0), assigned = logId("t1", 1), inv = logId("t1", 2), locked = logId("t1", 3), b = logId("t1", 4);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is("t1")), new Update().set("timeLogs.2.invoiceId", "inv-9"), "tasks");
        mongoTemplate.getCollection("sch_sheets").insertOne(new Document("_id", workspaceId + ":" + MEMBER + ":2025-11-10").append("organizationId", workspaceId).append("email", MEMBER).append("weekStart", "2025-11-10").append("status", "APPROVED"));
        JsonNode p = owner(post(U + "/preview"), batch(
                map("t1", a, "admin@test.com", "TIMESHEET_RECORD", "Paper timesheet week 46"),            // ok
                map("t1", a, "admin@test.com", "TIMESHEET_RECORD", "Paper timesheet week 46"),            // same entry twice
                map("t1", assigned, "admin@test.com", "CALENDAR", "Calendar shows it"),
                map("t1", inv, "admin@test.com", "CALENDAR", "Calendar shows it"),
                map("t1", locked, MEMBER, "CALENDAR", "Calendar shows it"),
                map("t1", b, "stranger@elsewhere.test", "CALENDAR", "Calendar shows it"),
                map("t1", b, OWNER, "CALENDAR", "Calendar shows it"),
                map("t1", b, MEMBER, "GUESS", "Calendar shows it"),
                map("t1", b, MEMBER, "OTHER", "no"),
                map("nope", "x", MEMBER, "OTHER", "Some evidence here")), 200);
        List<String> codes = new java.util.ArrayList<>(); for (JsonNode r : p.get("rows")) codes.add(r.get("ok").asBoolean() ? "OK" : r.get("code").asText());
        assertThat(codes).containsExactly("OK", "DUPLICATE_ROW", "ALREADY_ASSIGNED", "INVOICED", "WEEK_LOCKED", "NOT_A_MEMBER", "SELF_MAPPING", "EVIDENCE_TYPE", "EVIDENCE_REQUIRED", "NOT_FOUND");
        assertThat(p.get("okCount").asInt()).isEqualTo(1);
        assertThat(mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().getList("timeLogs", Document.class).get(0).get("loggedBy")).as("a preview changes nothing").isNull();
        assertThat(mongoTemplate.getCollection("time_attributions").countDocuments()).isZero();
    }

    @Test void applyingMapsOnlyGoodRowsAuditsThemAndTheTimeThenCountsForThePerson() throws Exception {
        task("t1", "p1", entry(null, 30, true, LocalDateTime.now().minusDays(2)), entry(null, 15, true, LocalDateTime.now().minusDays(2)));
        String a = logId("t1", 0), b = logId("t1", 1);
        assertThat(owner(post(U + "/apply"), "{\"mappings\":[" + map("t1", a, MEMBER, "MANAGER_RECORD", "Rota shows Member") + "]}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        JsonNode r = owner(post(U + "/apply"), batch(map("t1", a, MEMBER, "MANAGER_RECORD", "Rota shows Member on that day"), map("t1", b, "stranger@elsewhere.test", "OTHER", "Some evidence here")), 200);
        assertThat(r.get("applied").asInt()).isEqualTo(1); assertThat(r.get("skipped").asInt()).isEqualTo(1);
        Document first = mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().getList("timeLogs", Document.class).get(0);
        assertThat(first.getString("loggedBy")).isEqualTo(MEMBER); assertThat(first.getString("attributedBy")).isEqualTo(OWNER); assertThat(first.getString("attributionBatch")).isEqualTo(r.get("batch").asText());
        assertThat(owner(get(U), null, 200).get("count").asInt()).isEqualTo(1);
        assertThat(owner(get(U + "/history"), null, 200).get(0).get("evidence").asText()).contains("Rota");
        assertThat(mongoTemplate.getCollection("ops_audit").countDocuments(new Document("action", "ENTRIES_MAPPED"))).isEqualTo(1);
        JsonNode mine = member(get(T + "/month?month=" + java.time.YearMonth.from(LocalDateTime.now().minusDays(2))), null, 200);
        assertThat(mine.get("totalMinutes").asInt()).as("now in the person's own month").isEqualTo(30);
        // a second run finds it already assigned
        JsonNode again = owner(post(U + "/apply"), batch(map("t1", a, "admin@test.com", "OTHER", "Some evidence here")), 200);
        assertThat(again.get("rows").get(0).get("code").asText()).isEqualTo("ALREADY_ASSIGNED");
    }

    @Test void aBatchCanBeUndoneUnlessItWasInvoicedMeanwhile() throws Exception {
        owner(put(T + "/rates/" + MEMBER), "{\"billingRate\":100,\"costRate\":40}", 200);
        task("t1", "p1", entry(null, 60, true, LocalDateTime.now().minusDays(3)));
        String a = logId("t1", 0);
        String b1 = owner(post(U + "/apply"), batch(map("t1", a, MEMBER, "PERSON_CONFIRMED", "Member confirmed in writing")), 200).get("batch").asText();
        assertThat(owner(post(U + "/undo/" + b1), "{\"reason\":\"x\"}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        assertThat(owner(post(U + "/undo/" + b1), "{\"reason\":\"Wrong person, confirmed with HR\"}", 200).get("undone").asInt()).isEqualTo(1);
        assertThat(owner(get(U), null, 200).get("count").asInt()).as("back in quarantine").isEqualTo(1);
        owner(post(U + "/undo/" + b1), "{\"reason\":\"again please\"}", 404);
        String b2 = owner(post(U + "/apply"), batch(map("t1", a, MEMBER, "PERSON_CONFIRMED", "Member confirmed in writing")), 200).get("batch").asText();
        owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        assertThat(owner(post(U + "/undo/" + b2), "{\"reason\":\"Too late to change\"}", 409).get("code").asText()).isEqualTo("INVOICED");
        assertThat(mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().getList("timeLogs", Document.class).get(0).getString("loggedBy")).isEqualTo(MEMBER);
    }

    @Test void onlyAdministratorsMapAndOnlyOwnWorkspaceEntries() throws Exception {
        task("t1", "p1", entry(null, 30, true, old())); String a = logId("t1", 0);
        member(post(U + "/apply"), batch(map("t1", a, MEMBER, "OTHER", "Some evidence here")), 403);
        JsonNode r = outsider(post(U + "/apply"), batch(map("t1", a, "other-owner@test.com", "OTHER", "Some evidence here")), 200);
        assertThat(r.get("rows").get(0).get("code").asText()).as("another workspace's entry doesn't exist for them").isEqualTo("NOT_FOUND");
    }

    @Test void restrictedFinanceProfilesSeeInvoicesOnlyWithTheFinancialsCapability() throws Exception {
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        owner(put(T + "/rates/" + MEMBER), "{\"billingRate\":60,\"costRate\":0}", 200);
        owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        com.prowosma.backend.model.AccessProfile plain = new com.prowosma.backend.model.AccessProfile(); plain.setOrganizationId(workspaceId); plain.setName("No money"); plain.setScope("ASSIGNED_ONLY"); plain = profiles.save(plain);
        com.prowosma.backend.model.AccessProfile fin = new com.prowosma.backend.model.AccessProfile(); fin.setOrganizationId(workspaceId); fin.setName("Finance"); fin.setScope("ASSIGNED_ONLY"); fin.setCapabilities(List.of(com.prowosma.backend.access.AccessConstants.CAP_VIEW_FINANCIALS)); fin = profiles.save(fin);
        com.prowosma.backend.model.WorkspaceConfig cfg = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { var c = new com.prowosma.backend.model.WorkspaceConfig(); c.setWorkspaceId(workspaceId); return c; });
        cfg.setAccessControlEnabled(true); configs.save(cfg);
        try {
            var tm = teamMemberRepository.findAllByEmailAndOrganizationId("admin@test.com", workspaceId).get(0);
            tm.setAccessProfileId(plain.getId()); teamMemberRepository.save(tm);
            assertThat(call(get("/api/time/invoices"), adminToken(), workspaceId, null).getResponse().getStatus()).as("an admin whose profile has no financials").isEqualTo(403);
            assertThat(call(post("/api/time/invoices/generate"), adminToken(), workspaceId, "{\"projectId\":\"p1\",\"hourlyRate\":5}").getResponse().getStatus()).isEqualTo(403);
            assertThat(call(post("/api/time/invoices"), adminToken(), workspaceId, "{}").getResponse().getStatus()).isEqualTo(403);
            assertThat(call(get("/api/time/report"), adminToken(), workspaceId, null).getResponse().getContentAsString()).as("the report hides rates and amounts from them").contains("\"totalAmount\":0.0");
            tm.setAccessProfileId(fin.getId()); teamMemberRepository.save(tm);
            var gated = call(get("/api/time/invoices"), adminToken(), workspaceId, null).getResponse();
            assertThat(gated.getStatus()).as("a restricted profile that includes VIEW_FINANCIALS reaches invoices (KI-144, decided 2026-12-31): " + gated.getContentAsString()).isEqualTo(200);
            tm.setAccessProfileId(plain.getId()); teamMemberRepository.save(tm);
            assertThat(call(get("/api/time/invoices"), adminToken(), workspaceId, null).getResponse().getContentAsString()).as("without the capability the gate still refuses").contains("ACCESS_RESTRICTED");
            tm.setAccessProfileId(fin.getId()); teamMemberRepository.save(tm);
            com.prowosma.backend.model.AccessProfile all = new com.prowosma.backend.model.AccessProfile(); all.setOrganizationId(workspaceId); all.setName("Everything"); all.setScope("ALL"); all = profiles.save(all);
            tm.setAccessProfileId(all.getId()); teamMemberRepository.save(tm);
            assertThat(call(get("/api/time/invoices"), adminToken(), workspaceId, null).getResponse().getStatus()).as("a profile with scope ALL is not restricted").isEqualTo(200);
            assertThat(call(get("/api/time/invoices"), ownerToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(200);
        } finally { cfg.setAccessControlEnabled(false); configs.save(cfg); }
    }
}
