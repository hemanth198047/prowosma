package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.timeplan.TimeRounding;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** TIM-010 beyond the weekly timesheet: rounding, rates, costing, budgets, invoices from time, capacity forecast with leave, balancing, corrections, focus sessions, recurring appointments. */
class TimePlanApiTest extends OpsApiTestBase {
    @org.springframework.beans.factory.annotation.Autowired com.prowosma.backend.repository.WorkspaceConfigRepository configs;
    static final String T = "/api/timeplan";
    static final String OWNER = "owner@test.com", MEMBER = "member@test.com";

    @BeforeEach void clean() {
        for (String c : new String[]{"time_policy", "time_rates", "time_alloc", "time_budgets", "time_focus", "time_focus_goals", "time_corrections", "time_invoice_locks", "sch_hours", "sch_types", "sch_bookings", "sch_locks", "sch_sheets", "attendance_requests", "invoices", "projects", "counters", "time_dayplans"}) mongoTemplate.remove(new Query(), c);
        mongoTemplate.getCollection("tasks").deleteMany(new Document());
        mongoTemplate.getCollection("projects").insertOne(new Document("_id", "p1").append("organizationId", workspaceId).append("name", "Alpha"));
        mongoTemplate.getCollection("projects").insertOne(new Document("_id", "pX").append("organizationId", otherWorkspaceId).append("name", "Other company"));
    }
    static Date at(LocalDateTime t) { return Date.from(t.atZone(ZoneId.systemDefault()).toInstant()); }
    Document entry(String who, int minutes, boolean billable, LocalDateTime when) { return new Document("_id", java.util.UUID.randomUUID().toString()).append("loggedBy", who).append("minutes", minutes).append("billable", billable).append("hourlyRate", 0.0).append("loggedAt", at(when)); }
    String task(String id, String project, Document... logs) {
        mongoTemplate.getCollection("tasks").insertOne(new Document("_id", id).append("organizationId", workspaceId).append("projectId", project).append("title", "Task " + id).append("status", "TODO").append("timeLogs", List.of(logs)));
        return id;
    }
    String rate(String email, String billing, String cost) throws Exception { owner(put(T + "/rates/" + email), "{\"billingRate\":" + billing + ",\"costRate\":" + cost + "}", 200); return email; }
    static String allDays() { StringBuilder b = new StringBuilder("["); for (int d = 1; d <= 7; d++) b.append(d > 1 ? "," : "").append("{\"day\":").append(d).append(",\"start\":\"09:00\",\"end\":\"17:00\"}"); return b.append("]").toString(); }
    void hours(String email, String weekly, String daysOff) { mongoTemplate.getCollection("sch_hours").insertOne(Document.parse("{\"_id\":\"" + workspaceId + ":" + email + "\",\"organizationId\":\"" + workspaceId + "\",\"email\":\"" + email + "\",\"timezone\":\"UTC\",\"weekly\":" + weekly + ",\"daysOff\":" + daysOff + "}")); }
    static String weekdays(int hoursPerDay) { StringBuilder b = new StringBuilder("["); for (int d = 1; d <= 5; d++) b.append(d > 1 ? "," : "").append("{\"day\":").append(d).append(",\"start\":\"09:00\",\"end\":\"").append(String.format("%02d", 9 + hoursPerDay)).append(":00\"}"); return b.append("]").toString(); }

    @Test void roundingRulesAreExactAndNeverChangeTheLoggedMinutes() {
        assertThat(TimeRounding.apply(10, "UP", 15, 0)).isEqualTo(15);
        assertThat(TimeRounding.apply(15, "UP", 15, 0)).isEqualTo(15);
        assertThat(TimeRounding.apply(16, "DOWN", 15, 0)).isEqualTo(15);
        assertThat(TimeRounding.apply(7, "NEAREST", 15, 0)).isEqualTo(0 + 0);
        assertThat(TimeRounding.apply(8, "NEAREST", 15, 0)).isEqualTo(15);
        assertThat(TimeRounding.apply(7, "NEAREST", 15, 15)).as("minimum applies to any non-zero entry").isEqualTo(15);
        assertThat(TimeRounding.apply(0, "UP", 15, 15)).isZero();
        assertThat(TimeRounding.apply(37, "NONE", 15, 0)).isEqualTo(37);
    }

    @Test void policyIsValidatedAndOnlyManagersChangeIt() throws Exception {
        assertThat(owner(put(T + "/policy"), "{\"roundingMode\":\"SIDEWAYS\"}", 400).get("code").asText()).isEqualTo("INVALID_MODE");
        assertThat(owner(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":7}", 400).get("code").asText()).isEqualTo("INVALID_STEP");
        member(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":15}", 403);
        JsonNode p = owner(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":15,\"minimumMin\":15,\"dailyOvertimeMin\":480,\"weeklyOvertimeMin\":2400}", 200);
        assertThat(p.get("incrementMin").asInt()).isEqualTo(15);
        assertThat(member(get(T + "/policy"), null, 200).get("roundingMode").asText()).as("anyone in the workspace can read the rule").isEqualTo("UP");
        assertThat(outsider(get(T + "/policy"), null, 200).get("roundingMode").asText()).as("another workspace has its own").isEqualTo("NONE");
    }

    @Test void ratesAreManagerOnlyForMembersOnlyAndCostingUsesTheRoundingRule() throws Exception {
        member(get(T + "/rates"), null, 403); member(put(T + "/rates/" + MEMBER), "{\"billingRate\":1}", 403); member(get(T + "/costing"), null, 403);
        assertThat(owner(put(T + "/rates/stranger@elsewhere.test"), "{\"billingRate\":1}", 400).get("code").asText()).isEqualTo("NOT_A_MEMBER");
        assertThat(owner(put(T + "/rates/" + MEMBER), "{\"billingRate\":-5}", 400).get("code").asText()).isEqualTo("INVALID_AMOUNT");
        rate(MEMBER, "100", "40");
        owner(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":15}", 200);
        LocalDateTime now = LocalDateTime.now().minusHours(1);
        task("t1", "p1", entry(MEMBER, 10, true, now), entry(MEMBER, 20, true, now), entry(MEMBER, 30, false, now));
        JsonNode c = owner(get(T + "/costing?projectId=p1"), null, 200).get(0);
        assertThat(c.get("minutes").asInt()).isEqualTo(60);
        assertThat(c.get("billableMinutes").asInt()).as("10 and 20 minutes round up to 15 and 30").isEqualTo(45);
        assertThat(c.get("billableValue").decimalValue()).isEqualByComparingTo("75.00");
        assertThat(c.get("cost").decimalValue()).as("cost is on the raw 60 minutes at 40 an hour").isEqualByComparingTo("40.00");
        assertThat(c.get("margin").decimalValue()).isEqualByComparingTo("35.00");
        assertThat(c.get("budgetStatus").asText()).isEqualTo("NONE");
        owner(get(T + "/costing?projectId=pX"), null, 404);
        owner(put(T + "/budgets/pX"), "{\"budgetHours\":10}", 404);
        JsonNode b = owner(put(T + "/budgets/p1"), "{\"budgetHours\":1.2,\"budgetAmount\":500,\"alertPercent\":80}", 200);
        assertThat(b.get("budgetMinutes").asInt()).isEqualTo(72);
        assertThat(b.get("percentOfHours").asDouble()).isEqualTo(83.3);
        assertThat(b.get("budgetStatus").asText()).isEqualTo("WARNING");
        assertThat(owner(put(T + "/budgets/p1"), "{\"budgetHours\":0.5}", 200).get("budgetStatus").asText()).isEqualTo("OVER");
        for (JsonNode oc : outsider(get(T + "/costing"), null, 200)) assertThat(oc.get("projectId").asText()).as("another workspace sees none of ours").isNotEqualTo("p1");
    }

    @Test void invoicesFromTimeUseExactMoneyBillEachEntryOnceAndBelongToOneWorkspace() throws Exception {
        rate(MEMBER, "100", "40");
        owner(put(T + "/policy"), "{\"roundingMode\":\"NONE\",\"incrementMin\":1}", 200);
        LocalDateTime now = LocalDateTime.now().minusHours(1);
        task("t1", "p1", entry(MEMBER, 20, true, now), entry(MEMBER, 20, true, now), entry(MEMBER, 20, true, now), entry(MEMBER, 45, false, now));
        String body = "{\"projectId\":\"p1\",\"clientName\":\"Acme\",\"taxRate\":18}";
        JsonNode inv = owner(post("/api/time/invoices/generate"), body, 200);
        assertThat(inv.get("lineItems")).hasSize(1);
        assertThat(inv.get("lineItems").get(0).get("minutes").asInt()).isEqualTo(60);
        assertThat(inv.get("subtotal").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(inv.get("taxAmount").decimalValue()).isEqualByComparingTo("18.00");
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("118.00");
        assertThat(owner(post("/api/time/invoices/generate"), body, 422).toString()).as("the same time is not billed twice").contains("no billable time left");
        String id = inv.get("id").asText();
        // someone else's workspace can neither read nor change nor delete it, and can't invoice our project
        outsider(put("/api/time/invoices/" + id), "{\"status\":\"PAID\"}", 404); outsider(delete("/api/time/invoices/" + id), null, 404);
        outsider(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 404);
        // invoiced entries are frozen
        Document t = mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first();
        String logId = ((List<Document>) t.get("timeLogs")).get(0).getString("_id");
        assertThat(owner(put(T + "/tasks/t1/logs/" + logId), "{\"minutes\":5,\"reason\":\"oops\"}", 409).get("code").asText()).isEqualTo("INVOICED");
        // a draft goes away and frees its time; a sent invoice is a record and stays
        owner(delete("/api/time/invoices/" + id), null, 200);
        JsonNode again = owner(post("/api/time/invoices/generate"), body, 200);
        owner(put("/api/time/invoices/" + again.get("id").asText()), "{\"status\":\"SENT\"}", 200);
        owner(delete("/api/time/invoices/" + again.get("id").asText()), null, 409);
    }

    @Test void timeWithNoRateStopsTheInvoiceUnlessARateIsTyped() throws Exception {
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        assertThat(owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 422).toString()).contains("no rate");
        JsonNode inv = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\",\"hourlyRate\":50}", 200);
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("50.00");
        owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\",\"taxRate\":500}", 400);
    }

    @Test void roundingAppliesToTheInvoiceToo() throws Exception {
        rate(MEMBER, "60", "0");
        owner(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":30}", 200);
        task("t1", "p1", entry(MEMBER, 5, true, LocalDateTime.now().minusHours(1)), entry(MEMBER, 31, true, LocalDateTime.now().minusHours(1)));
        JsonNode inv = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        assertThat(inv.get("lineItems").get(0).get("minutes").asInt()).as("5 -> 30 and 31 -> 60").isEqualTo(90);
        assertThat(inv.get("subtotal").decimalValue()).isEqualByComparingTo("90.00");
    }

    @Test void capacityCountsDaysOffAndApprovedLeaveAndOverBookingGetsASuggestion() throws Exception {
        LocalDate monday = LocalDate.now().plusWeeks(1).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        hours(MEMBER, weekdays(8), "[\"" + monday.plusDays(1) + "\"]");           // 40h less a day off = 32h
        hours(OWNER, weekdays(8), "[]");                                          // 40h
        mongoTemplate.getCollection("attendance_requests").insertOne(new Document("_id", "l1").append("organizationId", workspaceId).append("kind", "LEAVE").append("status", "APPROVED").append("email", MEMBER).append("fromDate", monday.plusDays(2).toString()).append("toDate", monday.plusDays(2).toString()).append("halfDay", true));
        mongoTemplate.getCollection("attendance_requests").insertOne(new Document("_id", "l2").append("organizationId", workspaceId).append("kind", "LEAVE").append("status", "PENDING").append("email", MEMBER).append("fromDate", monday.plusDays(3).toString()).append("toDate", monday.plusDays(3).toString()));
        JsonNode f = owner(get(T + "/forecast?from=" + monday + "&weeks=2"), null, 200);
        JsonNode mem = null; for (JsonNode p : f.get("people")) if (p.get("email").asText().equals(MEMBER)) mem = p;
        assertThat(mem.get("weeks").get(0).get("capacityHours").asDouble()).as("40 - 8 day off - 4 half-day leave; pending leave doesn't count").isEqualTo(28.0);
        assertThat(mem.get("weeks").get(0).get("leaveHours").asDouble()).isEqualTo(12.0);
        assertThat(mem.get("weeks").get(1).get("capacityHours").asDouble()).isEqualTo(40.0);
        // plan 36h a week for the member on project p1: over in week 1 (28h), fine in week 2 (40h)
        owner(post(T + "/allocations"), "{\"projectId\":\"pX\",\"email\":\"" + MEMBER + "\",\"hoursPerWeek\":10,\"fromDate\":\"" + monday + "\",\"toDate\":\"" + monday.plusDays(13) + "\"}", 404);
        JsonNode a = owner(post(T + "/allocations"), "{\"projectId\":\"p1\",\"email\":\"" + MEMBER + "\",\"hoursPerWeek\":36,\"fromDate\":\"" + monday + "\",\"toDate\":\"" + monday.plusDays(13) + "\"}", 201);
        f = owner(get(T + "/forecast?from=" + monday + "&weeks=2"), null, 200);
        for (JsonNode p : f.get("people")) if (p.get("email").asText().equals(MEMBER)) mem = p;
        assertThat(mem.get("weeks").get(0).get("status").asText()).isEqualTo("OVER");
        assertThat(mem.get("weeks").get(1).get("status").asText()).isEqualTo("OK");
        assertThat(f.get("demand").size()).isEqualTo(2);
        JsonNode moves = owner(get(T + "/balance?from=" + monday + "&weeks=2"), null, 200);
        assertThat(moves).hasSize(1);
        assertThat(moves.get(0).get("type").asText()).isEqualTo("MOVE");
        assertThat(moves.get(0).get("from").asText()).isEqualTo(MEMBER);
        assertThat(moves.get(0).get("to").asText()).isEqualTo(OWNER);
        assertThat(moves.get(0).get("hours").asDouble()).isEqualTo(8.0);
        assertThat(owner(get(T + "/allocations"), null, 200).get(0).get("hoursPerWeek").asDouble()).as("suggestions change nothing").isEqualTo(36.0);
        // people see only their own plans and capacity; balancing is for managers; plans are validated
        assertThat(member(get(T + "/forecast?from=" + monday + "&weeks=1"), null, 200).get("people")).hasSize(1);
        member(get(T + "/balance?from=" + monday), null, 403); member(post(T + "/allocations"), "{}", 403);
        assertThat(owner(post(T + "/allocations"), "{\"projectId\":\"p1\",\"email\":\"nobody@x.test\",\"hoursPerWeek\":5,\"fromDate\":\"" + monday + "\",\"toDate\":\"" + monday + "\"}", 400).get("code").asText()).isEqualTo("NOT_A_MEMBER");
        assertThat(owner(post(T + "/allocations"), "{\"projectId\":\"p1\",\"email\":\"" + MEMBER + "\",\"hoursPerWeek\":5,\"fromDate\":\"" + monday.plusDays(3) + "\",\"toDate\":\"" + monday + "\"}", 400).get("code").asText()).isEqualTo("INVALID_RANGE");
        owner(get(T + "/forecast?weeks=40"), null, 400);
        outsider(delete(T + "/allocations/" + a.get("id").asText()), null, 404);
        owner(delete(T + "/allocations/" + a.get("id").asText()), null, 204);
    }

    @Test void noOneFreeIsReportedHonestly() throws Exception {
        LocalDate monday = LocalDate.now().plusWeeks(1).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        hours(MEMBER, weekdays(8), "[]");
        owner(post(T + "/allocations"), "{\"projectId\":\"p1\",\"email\":\"" + MEMBER + "\",\"hoursPerWeek\":50,\"fromDate\":\"" + monday + "\",\"toDate\":\"" + monday.plusDays(4) + "\"}", 201);
        assertThat(owner(get(T + "/balance?from=" + monday + "&weeks=1"), null, 200).get(0).get("type").asText()).isEqualTo("NO_ONE_FREE");
    }

    @Test void overtimeAndMonthlyEntriesFollowThePolicy() throws Exception {
        owner(put(T + "/policy"), "{\"roundingMode\":\"NONE\",\"incrementMin\":1,\"dailyOvertimeMin\":480}", 200);
        LocalDate monday = LocalDate.now().minusWeeks(1).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        task("t1", "p1", entry(MEMBER, 300, true, monday.atTime(9, 0)), entry(MEMBER, 300, true, monday.atTime(15, 0)), entry(MEMBER, 120, true, monday.plusDays(1).atTime(10, 0)));
        JsonNode o = member(get(T + "/overtime?week=" + monday), null, 200);
        assertThat(o.get("configured").asBoolean()).isTrue();
        assertThat(o.get("people")).hasSize(1);
        assertThat(o.get("people").get(0).get("overtimeMinutes").asInt()).as("600 minutes in a day against a 480 limit").isEqualTo(120);
        owner(put(T + "/policy"), "{\"weeklyOvertimeMin\":600}", 200);
        assertThat(member(get(T + "/overtime?week=" + monday), null, 200).get("people").get(0).get("overtimeMinutes").asInt()).as("larger of daily (120) and weekly (720-600=120), not the sum").isEqualTo(120);
        JsonNode m = member(get(T + "/month?month=" + java.time.YearMonth.from(monday)), null, 200);
        assertThat(m.get("totalMinutes").asInt()).isGreaterThanOrEqualTo(720);
        assertThat(m.get("days").size()).isEqualTo(java.time.YearMonth.from(monday).lengthOfMonth());
        member(get(T + "/month?month=" + java.time.YearMonth.from(monday) + "&email=" + OWNER), null, 403);
        member(get(T + "/month?month=2026-13"), null, 400);
    }

    @Test void correctionsNeedAReasonKeepTheOriginalAndRespectLockedWeeks() throws Exception {
        LocalDateTime when = LocalDateTime.now().minusHours(1);
        Document mine = entry(MEMBER, 60, true, when), owners = entry(OWNER, 30, true, when);
        task("t1", "p1", mine, owners);
        String id = mine.getString("_id");
        member(put(T + "/tasks/t1/logs/" + id), "{\"minutes\":45}", 400);
        member(put(T + "/tasks/t1/logs/" + owners.getString("_id")), "{\"minutes\":1,\"reason\":\"not mine\"}", 404);
        member(put(T + "/tasks/t1/logs/" + id), "{\"minutes\":0,\"reason\":\"typo fix\"}", 400);
        assertThat(member(put(T + "/tasks/t1/logs/" + id), "{\"minutes\":45,\"reason\":\"Stopped early\"}", 200).get("minutes").asInt()).isEqualTo(45);
        Document audit = mongoTemplate.getCollection("time_corrections").find().first();
        assertThat(((Document) audit.get("before")).getInteger("minutes")).isEqualTo(60);
        assertThat(audit.getString("by")).isEqualTo(MEMBER);
        outsider(put(T + "/tasks/t1/logs/" + id), "{\"minutes\":1,\"reason\":\"other workspace\"}", 404);
        // once the week is submitted the entry is frozen
        mongoTemplate.getCollection("sch_sheets").insertOne(new Document("_id", workspaceId + ":" + MEMBER + ":" + com.prowosma.backend.schedule.TimesheetGuard.weekStart(when.toLocalDate())).append("organizationId", workspaceId).append("email", MEMBER).append("weekStart", com.prowosma.backend.schedule.TimesheetGuard.weekStart(when.toLocalDate()).toString()).append("status", "SUBMITTED"));
        member(put(T + "/tasks/t1/logs/" + id), "{\"minutes\":50,\"reason\":\"after submit\"}", 409);
    }

    @Test void focusSessionsArePrivateOneAtATimeAndCanBecomeTimeOnATask() throws Exception {
        task("t1", "p1");
        owner(post(T + "/focus"), "{\"plannedMin\":2}", 400);
        member(post(T + "/focus"), "{\"plannedMin\":25,\"taskId\":\"nope\"}", 404);
        JsonNode s = member(post(T + "/focus"), "{\"goal\":\"Write the spec\",\"plannedMin\":25,\"taskId\":\"t1\"}", 201);
        assertThat(member(post(T + "/focus"), "{\"plannedMin\":25}", 409).get("code").asText()).isEqualTo("ALREADY_FOCUSING");
        assertThat(owner(get(T + "/focus"), null, 200).get("sessions")).as("nobody else sees it").isEmpty();
        assertThat(member(get(T + "/focus"), null, 200).get("active").get("id").asText()).isEqualTo(s.get("id").asText());
        String id = s.get("id").asText();
        owner(post(T + "/focus/" + id + "/stop"), "{}", 404);
        member(post(T + "/focus/" + id + "/stop"), "{\"logTime\":true}", 400);   // started a moment ago: under a minute isn't recorded
        Instant started = Instant.now().minusSeconds(30 * 60);
        mongoTemplate.getCollection("time_focus").updateOne(new Document("_id", id), new Document("$set", new Document("startedAt", Date.from(started))));
        JsonNode done = member(post(T + "/focus/" + id + "/stop"), "{\"logTime\":true,\"billable\":false}", 200);
        assertThat(done.get("status").asText()).isEqualTo("DONE");
        assertThat(done.get("actualMin").asInt()).isBetween(29, 31);
        assertThat(done.get("recordedAsTime").asBoolean()).isTrue();
        Document t = mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first();
        Document l = ((List<Document>) t.get("timeLogs")).get(0);
        assertThat(l.getString("loggedBy")).isEqualTo(MEMBER);
        assertThat(l.getBoolean("billable")).isFalse();
        member(post(T + "/focus/" + id + "/stop"), "{}", 409);
        member(put(T + "/focus-goal"), "{\"dailyGoalMin\":120}", 200);
        JsonNode mine = member(get(T + "/focus"), null, 200);
        assertThat(mine.get("dailyGoalMin").asInt()).isEqualTo(120);
        // a session is counted on the day it started, so one that began before local midnight is not part of today
        boolean beganYesterday = started.isBefore(LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant());
        if (beganYesterday) assertThat(mine.get("todayMinutes").asInt()).isZero(); else assertThat(mine.get("todayMinutes").asInt()).isBetween(29, 31);
        assertThat(mine.get("active").isNull()).isTrue();
    }

    @Test void aTimeEntryIsAlwaysRecordedForThePersonWhoSignedIn() throws Exception {
        task("t1", "p1");
        member(post("/api/tasks/t1/timelogs"), "{\"minutes\":30,\"loggedBy\":\"" + OWNER + "\",\"invoiceId\":\"fake\"}", 200);
        Document l = ((List<Document>) mongoTemplate.getCollection("tasks").find(new Document("_id", "t1")).first().get("timeLogs")).get(0);
        assertThat(l.getString("loggedBy")).isEqualTo(MEMBER);
        assertThat(l.getString("invoiceId")).isNull();
    }

    @Test void aWeeklyAppointmentIsBookedForAllWeeksOrNoneAndOneLinkCancelsTheSeries() throws Exception {
        String host = owner(get("/api/schedule/me"), null, 200).get("email").asText();
        owner(put("/api/schedule/hours"), "{\"timezone\":\"UTC\",\"weekly\":" + allDays() + "}", 200);
        JsonNode type = owner(post("/api/schedule/types"), "{\"name\":\"Weekly sync\",\"durationMin\":30,\"bufferMin\":0,\"minNoticeHours\":0,\"maxDaysAhead\":60,\"hosts\":[\"" + host + "\"]}", 201);
        String pid = type.get("publicId").asText(); LocalDate from = LocalDate.now().plusDays(2);
        JsonNode slots = om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + from + "&to=" + from)).andReturn().getResponse().getContentAsString());
        String slot = null; for (JsonNode s : slots) if (s.asText().startsWith(from + "T10:00")) slot = s.asText();
        String url = "/api/public/booking/" + pid + "/book";
        assertThat(mvc.perform(post(url).contentType("application/json").content("{\"start\":\"" + slot + "\",\"name\":\"P\",\"email\":\"p@c.test\",\"repeatWeeks\":13}")).andReturn().getResponse().getStatus()).isEqualTo(400);
        // week 3 is already taken by someone else: the series fails whole
        Instant third = Instant.parse(slot).plusSeconds(14L * 24 * 3600);
        assertThat(mvc.perform(post(url).contentType("application/json").content("{\"start\":\"" + third + "\",\"name\":\"Q\",\"email\":\"q@c.test\"}")).andReturn().getResponse().getStatus()).as("someone else takes week 3").isEqualTo(201);
        String blocker = owner(get("/api/schedule/bookings"), null, 200).get(0).get("id").asText();
        var clash = mvc.perform(post(url).contentType("application/json").content("{\"start\":\"" + slot + "\",\"name\":\"P\",\"email\":\"p@c.test\",\"repeatWeeks\":4}")).andReturn().getResponse();
        assertThat(clash.getStatus()).isEqualTo(409);
        assertThat(owner(get("/api/schedule/bookings"), null, 200)).as("nothing of the failed series was kept; only the other booking remains").hasSize(1);
        owner(delete("/api/schedule/bookings/" + blocker), null, 204);
        mongoTemplate.getCollection("sch_bookings").deleteMany(new Document());
        var ok = mvc.perform(post(url).contentType("application/json").content("{\"start\":\"" + slot + "\",\"name\":\"P\",\"email\":\"p@c.test\",\"repeatWeeks\":4}")).andReturn().getResponse();
        assertThat(ok.getStatus()).as(ok.getContentAsString()).isEqualTo(201);
        JsonNode booked = om.readTree(ok.getContentAsString());
        assertThat(booked.get("occurrences")).hasSize(4);
        assertThat(owner(get("/api/schedule/bookings"), null, 200)).hasSize(4);
        String token = booked.get("cancelToken").asText();
        assertThat(om.readTree(mvc.perform(get("/api/public/booking/cancel/" + token)).andReturn().getResponse().getContentAsString()).get("occurrences")).hasSize(4);
        assertThat(mvc.perform(post("/api/public/booking/cancel/" + token).contentType("application/json").content("{}")).andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(owner(get("/api/schedule/bookings"), null, 200)).isEmpty();
        assertThat(mongoTemplate.getCollection("sch_locks").countDocuments()).isZero();
    }

    @Test void companyHolidaysReduceCapacityButARegionalOneIsNotGuessed() throws Exception {
        LocalDate monday = LocalDate.now().plusWeeks(2).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        hours(MEMBER, weekdays(8), "[]");
        mongoTemplate.getCollection("workspaces").updateOne(new Document("_id", workspaceId), new Document("$set", new Document("holidays", List.of(
            new Document("name", "Founders day").append("date", monday.plusDays(1).toString()).append("recurring", false).append("region", "ALL"),
            new Document("name", "Regional").append("date", monday.plusDays(2).toString().substring(5)).append("recurring", true).append("region", "GB")))));
        try {
            JsonNode w = owner(get(T + "/forecast?from=" + monday + "&weeks=1"), null, 200).get("people").get(0).get("weeks").get(0);
            assertThat(w.get("capacityHours").asDouble()).as("one company holiday removed, the GB-only one not applied").isEqualTo(32.0);
            assertThat(w.get("leaveHours").asDouble()).isEqualTo(8.0);
        } finally { mongoTemplate.getCollection("workspaces").updateOne(new Document("_id", workspaceId), new Document("$unset", new Document("holidays", ""))); }
    }

    @Test void trendsShowWeekByWeekAndPeopleSeeOnlyTheirOwn() throws Exception {
        LocalDateTime now = LocalDateTime.now().minusHours(1);
        task("t1", "p1", entry(MEMBER, 120, true, now), entry(MEMBER, 60, false, now), entry(OWNER, 300, true, now));
        JsonNode m = member(get(T + "/trends?weeks=4"), null, 200);
        assertThat(m.get("weeks")).hasSize(4);
        JsonNode last = m.get("weeks").get(3);
        assertThat(last.get("loggedMinutes").asInt()).isEqualTo(180);
        assertThat(last.get("billablePercent").asDouble()).isEqualTo(66.7);
        assertThat(m.get("weeks").get(0).get("changeFromPreviousWeek").isNull()).isTrue();
        member(get(T + "/trends?weeks=4&email=" + OWNER), null, 403);
        assertThat(owner(get(T + "/trends?weeks=4"), null, 200).get("weeks").get(3).get("loggedMinutes").asInt()).as("manager sees everyone together").isEqualTo(480);
        owner(get(T + "/trends?weeks=1"), null, 400);
    }

    @Test void aDayPlanIsPrivateValidatedAndComparedWithTheTimeLogged() throws Exception {
        String today = LocalDate.now().toString();
        task("t1", "p1", entry(MEMBER, 90, true, LocalDateTime.now().minusMinutes(5)));
        member(put(T + "/day-plan?date=" + today), "{\"items\":[{\"text\":\"\",\"plannedMin\":30}]}", 400);
        JsonNode p = member(put(T + "/day-plan?date=" + today), "{\"items\":[{\"text\":\"Write the spec\",\"plannedMin\":120},{\"text\":\"Review\",\"plannedMin\":30,\"done\":true}]}", 200);
        assertThat(p.get("plannedMinutes").asInt()).isEqualTo(150);
        assertThat(p.get("loggedMinutes").asInt()).isEqualTo(90);
        assertThat(owner(get(T + "/day-plan?date=" + today), null, 200).get("items")).as("nobody else sees it").isEmpty();
    }

    @Test void oneInvoiceAtATimePerWorkspaceAndAStaleLockDoesNotBlockForever() throws Exception {
        rate(MEMBER, "60", "0");
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        mongoTemplate.getCollection("time_invoice_locks").insertOne(new Document("_id", workspaceId).append("at", new Date()));
        assertThat(owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 409).toString()).contains("being created");
        assertThat(owner(post("/api/time/invoices/generate"), "{}", 409).toString()).as("an all-projects invoice is blocked too").contains("being created");
        mongoTemplate.getCollection("time_invoice_locks").updateOne(new Document("_id", workspaceId), new Document("$set", new Document("at", new Date(System.currentTimeMillis() - 10 * 60_000))));
        owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        assertThat(mongoTemplate.getCollection("time_invoice_locks").countDocuments()).isZero();
    }

    @Test void invoiceStatusOnlyMovesForwardNumbersNeverRepeatAndTheCurrencyIsKept() throws Exception {
        rate(MEMBER, "60", "0");
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        JsonNode a = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\",\"currency\":\"inr\"}", 200);
        assertThat(a.get("currency").asText()).isEqualTo("INR");
        owner(post("/api/time/invoices/generate"), "{\"currency\":\"rupees\"}", 400);
        String id = a.get("id").asText();
        owner(put("/api/time/invoices/" + id), "{\"status\":\"PAID\"}", 409);
        owner(put("/api/time/invoices/" + id), "{\"status\":\"SENT\"}", 200);
        owner(put("/api/time/invoices/" + id), "{\"status\":\"DRAFT\"}", 409);
        owner(delete("/api/time/invoices/" + id), null, 409);
        assertThat(owner(put("/api/time/invoices/" + id), "{\"status\":\"PAID\"}", 200).get("paidAt").isNull()).isFalse();
        owner(put("/api/time/invoices/" + id), "{\"status\":\"SENT\"}", 409);
        // delete a draft and issue another: the number is new
        task("t2", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        JsonNode b = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        owner(delete("/api/time/invoices/" + b.get("id").asText()), null, 200);
        task("t3", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        JsonNode c = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        assertThat(c.get("invoiceNumber").asText()).isNotEqualTo(a.get("invoiceNumber").asText()).isNotEqualTo(b.get("invoiceNumber").asText());
    }

    @Test void aManualInvoiceCannotOverwriteAnotherWorkspacesInvoiceByQuotingItsId() throws Exception {
        rate(MEMBER, "60", "0");
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        JsonNode ours = owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        JsonNode theirs = outsider(post("/api/time/invoices"), "{\"id\":\"" + ours.get("id").asText() + "\",\"clientName\":\"Hijack\",\"lineItems\":[{\"description\":\"x\",\"amount\":10.005}],\"taxRate\":10}", 200);
        assertThat(theirs.get("id").asText()).isNotEqualTo(ours.get("id").asText());
        assertThat(theirs.get("subtotal").decimalValue()).as("exact money").isEqualByComparingTo("10.01");
        assertThat(theirs.get("total").decimalValue()).isEqualByComparingTo("11.01");
        assertThat(owner(get("/api/time/invoices"), null, 200).get("data").get(0).get("clientName").asText()).as("ours is untouched").isNotEqualTo("Hijack");
        outsider(post("/api/time/invoices"), "{\"lineItems\":[{\"description\":\"x\",\"amount\":-5}]}", 400);
    }

    @Test void invoicesAndTheirRatesAreHiddenFromPeopleWhoMaySeeNoFinancials() throws Exception {
        rate(MEMBER, "60", "0");
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
        int list = call(get("/api/time/invoices"), memberToken(), workspaceId, null).getResponse().getStatus();
        int gen = call(post("/api/time/invoices/generate"), memberToken(), workspaceId, "{\"projectId\":\"p1\",\"hourlyRate\":5}").getResponse().getStatus();
        assertThat(list).as("a plain member's invoice list (rates and amounts are for managers)").isEqualTo(403);
        assertThat(gen).isEqualTo(403);
    }

    @Test void approvedLeaveAndCompanyHolidaysTakeAPersonOffBookingPagesAndOutOfUtilizationCapacity() throws Exception {
        String host = owner(get("/api/schedule/me"), null, 200).get("email").asText();
        owner(put("/api/schedule/hours"), "{\"timezone\":\"UTC\",\"weekly\":" + allDays() + "}", 200);
        JsonNode type = owner(post("/api/schedule/types"), "{\"name\":\"Call\",\"durationMin\":30,\"minNoticeHours\":0,\"maxDaysAhead\":30,\"hosts\":[\"" + host + "\"]}", 201);
        String pid = type.get("publicId").asText(); LocalDate leaveDay = LocalDate.now().plusDays(3), holiday = LocalDate.now().plusDays(4), normal = LocalDate.now().plusDays(5);
        java.util.function.Function<LocalDate, Integer> slotsOn = d -> { try { int n = 0; for (JsonNode x : om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + d + "&to=" + d)).andReturn().getResponse().getContentAsString())) if (x.asText().startsWith(d.toString())) n++; return n; } catch (Exception e) { throw new RuntimeException(e); } };
        assertThat(slotsOn.apply(leaveDay)).isGreaterThan(0); assertThat(slotsOn.apply(holiday)).isGreaterThan(0);
        mongoTemplate.getCollection("attendance_requests").insertOne(new Document("_id", "lv").append("organizationId", workspaceId).append("kind", "LEAVE").append("status", "APPROVED").append("email", host).append("fromDate", leaveDay.toString()).append("toDate", leaveDay.toString()));
        mongoTemplate.getCollection("workspaces").updateOne(new Document("_id", workspaceId), new Document("$set", new Document("holidays", List.of(new Document("name", "Closed").append("date", holiday.toString()).append("recurring", false).append("region", "ALL")))));
        try {
            assertThat(slotsOn.apply(leaveDay)).as("on approved leave").isZero();
            assertThat(slotsOn.apply(holiday)).as("company holiday").isZero();
            assertThat(slotsOn.apply(normal)).isGreaterThan(0);
            JsonNode u = owner(get("/api/schedule/utilization?from=" + leaveDay + "&to=" + normal), null, 200);
            long cap = 0; for (JsonNode r : u) if (r.get("email").asText().equals(host)) cap = r.get("capacityMinutes").asLong();
            assertThat(cap).as("only the third day counts: 8 hours").isEqualTo(8 * 60);
        } finally { mongoTemplate.getCollection("workspaces").updateOne(new Document("_id", workspaceId), new Document("$unset", new Document("holidays", ""))); }
    }

    @Test void aRepeatBeyondThePagesBookingWindowIsRefusedAndNothingIsKept() throws Exception {
        String host = owner(get("/api/schedule/me"), null, 200).get("email").asText();
        owner(put("/api/schedule/hours"), "{\"timezone\":\"UTC\",\"weekly\":" + allDays() + "}", 200);
        JsonNode type = owner(post("/api/schedule/types"), "{\"name\":\"Short\",\"durationMin\":30,\"minNoticeHours\":0,\"maxDaysAhead\":10,\"hosts\":[\"" + host + "\"]}", 201);
        String pid = type.get("publicId").asText(); LocalDate from = LocalDate.now().plusDays(2);
        JsonNode slots = om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + from + "&to=" + from)).andReturn().getResponse().getContentAsString());
        var r = mvc.perform(post("/api/public/booking/" + pid + "/book").contentType("application/json").content("{\"start\":\"" + slots.get(0).asText() + "\",\"name\":\"P\",\"email\":\"p@c.test\",\"repeatWeeks\":4}")).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(409);
        assertThat(om.readTree(r.getContentAsString()).get("code").asText()).isEqualTo("OUTSIDE_WINDOW");
        assertThat(owner(get("/api/schedule/bookings"), null, 200)).isEmpty();
    }

    @Test void entriesListWhatBehindTheTotalsCostingListsProjectsWithNoTimeAndFocusDataStaysOutOfTheExport() throws Exception {
        LocalDateTime when = LocalDate.now().atTime(12, 0);   // a fixed time today, so the test doesn't depend on the hour it runs
        task("t1", "p1", entry(MEMBER, 60, true, when), entry(OWNER, 30, true, when));
        String d = LocalDate.now().toString();
        assertThat(member(get(T + "/entries?from=" + d + "&to=" + d), null, 200)).as("a member sees only their own").hasSize(1);
        assertThat(owner(get(T + "/entries?from=" + d + "&to=" + d), null, 200)).hasSize(2);
        member(get(T + "/entries?from=" + d + "&to=" + d + "&email=" + OWNER), null, 403);
        mongoTemplate.getCollection("projects").insertOne(new Document("_id", "pNew").append("organizationId", workspaceId).append("name", "Not started"));
        boolean listed = false; for (JsonNode c : owner(get(T + "/costing"), null, 200)) if (c.get("projectId").asText().equals("pNew")) listed = true;
        assertThat(listed).as("a budget can be set before any work starts").isTrue();
        owner(put(T + "/budgets/pNew"), "{\"budgetHours\":40}", 200);
        member(post(T + "/focus"), "{\"goal\":\"private\",\"plannedMin\":25}", 201);
        member(put(T + "/day-plan?date=" + d), "{\"items\":[{\"text\":\"private\",\"plannedMin\":5}]}", 200);
        JsonNode counts = owner(get("/api/workspace-data/export/preview"), null, 200);
        assertThat(counts.toString()).doesNotContain("time_focus").doesNotContain("time_dayplans");
    }

    @Test void ownersKeepTheirInvoicesWhenTheScheduleModuleIsSwitchedOff() throws Exception {
        rate(MEMBER, "60", "0");
        task("t1", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        var cfg = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { var n = new com.prowosma.backend.model.WorkspaceConfig(); n.setWorkspaceId(workspaceId); return n; });
        cfg.getFeatureFlags().put("schedule", false); configs.save(cfg);
        try {
            owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200);
            assertThat(owner(get("/api/time/invoices"), null, 200).get("data")).hasSize(1);
            assertThat(call(get("/api/time/invoices"), memberToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(403);
        } finally { cfg.getFeatureFlags().remove("schedule"); configs.save(cfg); }
    }

    @Test void invoiceNumbersContinueAfterTheHighestExistingEvenWhenTheCounterIsGoneAndThereAreGaps() throws Exception {
        rate(MEMBER, "60", "0");
        for (int k = 1; k <= 3; k++) {
            task("n" + k, "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
            assertThat(owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200).get("invoiceNumber").asText()).isEqualTo(String.format("INV-%04d", k));
        }
        String second = null; for (JsonNode inv : owner(get("/api/time/invoices"), null, 200).get("data")) if (inv.get("invoiceNumber").asText().equals("INV-0002")) second = inv.get("id").asText();
        owner(delete("/api/time/invoices/" + second), null, 200);
        mongoTemplate.getCollection("counters").deleteMany(new Document());   // as after a restore of older data
        task("n4", "p1", entry(MEMBER, 60, true, LocalDateTime.now().minusHours(1)));
        assertThat(owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200).get("invoiceNumber").asText()).as("two invoices remain but the highest is 3").isEqualTo("INV-0004");
    }

    @Test void theTimeReportAndCostingAgreeWithInvoicesOnRatesAndRounding() throws Exception {
        rate(MEMBER, "100", "0");
        owner(put(T + "/policy"), "{\"roundingMode\":\"UP\",\"incrementMin\":15}", 200);
        task("t1", "p1", entry(MEMBER, 10, true, LocalDateTime.now().minusHours(1)), entry(MEMBER, 30, false, LocalDateTime.now().minusHours(1)));
        JsonNode rep = owner(get("/api/time/report?projectId=p1"), null, 200);
        assertThat(rep.get("totalAmount").decimalValue()).as("10 minutes bill as 15 at 100 an hour; non-billable time is not money").isEqualByComparingTo("25.00");
        JsonNode cost = owner(get(T + "/costing?projectId=p1"), null, 200).get(0);
        assertThat(cost.get("billableValue").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(cost.get("uncostedMinutes").asInt()).as("nobody has a cost rate, so margin is overstated and says so").isEqualTo(40);
        assertThat(owner(post("/api/time/invoices/generate"), "{\"projectId\":\"p1\"}", 200).get("subtotal").decimalValue()).isEqualByComparingTo("25.00");
    }
}
