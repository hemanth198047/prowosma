package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** TIM-010: working hours, timesheet submit/approve/reject/lock/reopen, utilization, appointment booking with no double booking, and room reservations. */
class SchedulePlanApiTest extends OpsApiTestBase {
    static final String S = "/api/schedule";
    static final String WEEK = "2025-03-03"; // a Monday long past

    @BeforeEach void clean() {
        for (String c : new String[]{"sch_hours", "sch_sheets", "sch_types", "sch_bookings", "sch_locks", "sch_resources"}) mongoTemplate.remove(new Query(), c);
        mongoTemplate.getCollection("tasks").deleteMany(new Document("organizationId", workspaceId));
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("sch")) mongoTemplate.remove(new Query(), n);
    }
    void log(String who, int minutes, boolean billable, String day) {
        LocalDate d = LocalDate.parse(day);
        mongoTemplate.getCollection("tasks").insertOne(new Document("_id", java.util.UUID.randomUUID().toString()).append("organizationId", workspaceId).append("projectId", "p1").append("title", "T")
            .append("timeLogs", List.of(new Document("loggedBy", who).append("minutes", minutes).append("billable", billable).append("loggedAt", Date.from(d.atTime(11, 0).atZone(java.time.ZoneId.systemDefault()).toInstant())))));
    }
    String myEmail(String tokenOwner) throws Exception { return owner(get(S + "/me"), null, 200).get("email").asText(); }
    static String allDays() { StringBuilder b = new StringBuilder("["); for (int d = 1; d <= 7; d++) b.append(d > 1 ? "," : "").append("{\"day\":").append(d).append(",\"start\":\"09:00\",\"end\":\"17:00\"}"); return b.append("]").toString(); }

    @Test void workingHoursAreValidatedAndOnlyManagersEditOthers() throws Exception {
        assertThat(owner(put(S + "/hours"), "{\"timezone\":\"Nowhere/Land\"}", 400).get("code").asText()).isEqualTo("INVALID_TIMEZONE");
        assertThat(owner(put(S + "/hours"), "{\"weekly\":[{\"day\":8,\"start\":\"09:00\",\"end\":\"10:00\"}]}", 400).get("code").asText()).isEqualTo("INVALID_HOURS");
        assertThat(owner(put(S + "/hours"), "{\"weekly\":[{\"day\":1,\"start\":\"10:00\",\"end\":\"09:00\"}]}", 400).get("code").asText()).as("ends after it starts").isEqualTo("INVALID_HOURS");
        assertThat(owner(put(S + "/hours"), "{\"weekly\":[{\"day\":1,\"start\":\"09:00\",\"end\":\"12:00\"},{\"day\":1,\"start\":\"11:00\",\"end\":\"13:00\"}]}", 400).get("code").asText()).as("windows must not overlap").isEqualTo("OVERLAP");
        assertThat(owner(put(S + "/hours"), "{\"timezone\":\"Asia/Kolkata\",\"weekly\":" + allDays() + ",\"daysOff\":[\"2030-01-02\",\"2030-01-01\"]}", 200).get("daysOff").get(0).asText()).as("sorted").isEqualTo("2030-01-01");
        member(put(S + "/hours?email=" + myEmail(null)), "{\"weekly\":[]}", 403);
    }

    @Test void aTimesheetIsFrozenOnSubmitDecidedByAnotherManagerAndCanBeReopenedWithAReason() throws Exception {
        log("member@test.com", 120, true, "2025-03-04"); log("member@test.com", 60, false, "2025-03-05"); log("member@test.com", 30, true, "2025-03-12");
        JsonNode week = member(get(S + "/timesheet?week=" + WEEK), null, 200);
        assertThat(week.get("totalMinutes").asInt()).isEqualTo(180);
        assertThat(week.get("billableMinutes").asInt()).isEqualTo(120);
        assertThat(week.get("status").asText()).isEqualTo("OPEN");
        member(post(S + "/timesheet/submit"), "{\"week\":\"2999-01-04\"}", 400);
        member(post(S + "/timesheet/submit"), "{\"week\":\"2025-03-24\"}", 400);
        JsonNode sheet = member(post(S + "/timesheet/submit"), "{\"week\":\"" + WEEK + "\"}", 200);
        assertThat(sheet.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(member(post(S + "/timesheet/submit"), "{\"week\":\"" + WEEK + "\"}", 409).get("code").asText()).isEqualTo("ALREADY_SUBMITTED");
        member(get(S + "/timesheets/pending"), null, 403);
        String id = owner(get(S + "/timesheets/pending"), null, 200).get(0).get("id").asText();
        owner(post(S + "/timesheets/" + id + "/reject"), "{\"note\":\" \"}", 400);
        assertThat(owner(post(S + "/timesheets/" + id + "/reject"), "{\"note\":\"Missing Friday\"}", 200).get("status").asText()).isEqualTo("REJECTED");
        assertThat(member(post(S + "/timesheet/submit"), "{\"week\":\"" + WEEK + "\"}", 200).get("status").asText()).as("a rejected week can be submitted again").isEqualTo("SUBMITTED");
        owner(post(S + "/timesheets/" + id + "/lock"), null, 409);
        assertThat(owner(post(S + "/timesheets/" + id + "/approve"), null, 200).get("status").asText()).isEqualTo("APPROVED");
        owner(post(S + "/timesheets/" + id + "/approve"), null, 409);
        assertThat(owner(post(S + "/timesheets/" + id + "/lock"), null, 200).get("status").asText()).isEqualTo("LOCKED");
        owner(post(S + "/timesheets/" + id + "/reopen"), "{\"reason\":\"\"}", 400);
        owner(post(S + "/timesheets/" + id + "/reopen"), "{\"reason\":\"Payroll correction\"}", 204);
        assertThat(member(get(S + "/timesheet?week=" + WEEK), null, 200).get("decisionNote").asText()).startsWith("Reopened");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, post(S + "/timesheets/" + id + "/approve"), null, 404)).isNotNull();
    }

    @Test void nobodyApprovesTheirOwnTimesheet() throws Exception {
        log("member@test.com", 60, true, "2025-03-04");
        member(post(S + "/timesheet/submit"), "{\"week\":\"" + WEEK + "\"}", 200);
        String ownerEmail = myEmail(null);
        log(ownerEmail, 90, true, "2025-03-04");
        owner(post(S + "/timesheet/submit"), "{\"week\":\"" + WEEK + "\"}", 200);
        JsonNode pending = owner(get(S + "/timesheets/pending"), null, 200);
        String mine = null; for (JsonNode p : pending) if (p.get("email").asText().equalsIgnoreCase(ownerEmail)) mine = p.get("id").asText();
        assertThat(owner(post(S + "/timesheets/" + mine + "/approve"), null, 403)).isNotNull();
    }

    @Test void utilizationIsCapacityVersusLoggedAndMembersSeeOnlyThemselves() throws Exception {
        String email = myEmail(null);
        owner(put(S + "/hours"), "{\"timezone\":\"UTC\",\"weekly\":[{\"day\":1,\"start\":\"09:00\",\"end\":\"17:00\"}]}", 200);
        log(email, 240, true, "2025-03-03");
        JsonNode u = owner(get(S + "/utilization?from=2025-03-03&to=2025-03-09"), null, 200);
        JsonNode row = null; for (JsonNode r : u) if (r.get("email").asText().equals(email)) row = r;
        assertThat(row.get("capacityMinutes").asInt()).as("one Monday of 8 hours").isEqualTo(480);
        assertThat(row.get("loggedMinutes").asInt()).isEqualTo(240);
        assertThat(row.get("billableMinutes").asInt()).isEqualTo(240);
        owner(get(S + "/utilization?from=2025-03-09&to=2025-03-03"), null, 400);
        owner(get(S + "/utilization?from=2025-01-01&to=2025-12-31"), null, 400);
        assertThat(member(get(S + "/utilization?from=2025-03-03&to=2025-03-09"), null, 200).toString()).doesNotContain(email);
    }

    @Test void publicBookingNeverDoubleBooksAndACancelLinkFreesTheTime() throws Exception {
        String host = myEmail(null);
        owner(put(S + "/hours"), "{\"timezone\":\"UTC\",\"weekly\":" + allDays() + "}", 200);
        owner(post(S + "/types"), "{\"name\":\"\"}", 400);
        owner(post(S + "/types"), "{\"name\":\"Intro\",\"durationMin\":33}", 400);
        JsonNode t = owner(post(S + "/types"), "{\"name\":\"Intro call\",\"durationMin\":30,\"bufferMin\":0,\"minNoticeHours\":0,\"maxDaysAhead\":30,\"hosts\":[\"" + host + "\"]}", 201);
        String pid = t.get("publicId").asText();
        mvc.perform(get("/api/public/booking/nope")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        LocalDate from = LocalDate.now().plusDays(2);
        JsonNode slots = om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + from + "&to=" + from)).andReturn().getResponse().getContentAsString());
        assertThat(slots.size()).isGreaterThan(0);
        String slot = null; for (JsonNode s : slots) if (s.asText().startsWith(from + "T10:00")) slot = s.asText();
        assertThat(slot).as("10:00 UTC is inside working hours").isNotNull();
        String body = "{\"start\":\"" + slot + "\",\"name\":\"Priya\",\"email\":\"priya@c.test\"}";
        var first = mvc.perform(post("/api/public/booking/" + pid + "/book").contentType("application/json").content(body)).andReturn().getResponse();
        assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(201);
        String token = om.readTree(first.getContentAsString()).get("cancelToken").asText();
        var second = mvc.perform(post("/api/public/booking/" + pid + "/book").contentType("application/json").content(body.replace("priya@", "ravi@"))).andReturn().getResponse();
        assertThat(second.getStatus()).isEqualTo(409);
        assertThat(om.readTree(second.getContentAsString()).get("code").asText()).isEqualTo("SLOT_TAKEN");
        JsonNode after = om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + from + "&to=" + from)).andReturn().getResponse().getContentAsString());
        assertThat(after.toString()).doesNotContain(slot);
        assertThat(owner(get(S + "/bookings"), null, 200)).hasSize(1);
        assertThat(mvc.perform(post("/api/public/booking/cancel/" + token).contentType("application/json").content("{}")).andReturn().getResponse().getStatus()).isEqualTo(204);
        JsonNode freed = om.readTree(mvc.perform(get("/api/public/booking/" + pid + "/slots?from=" + from + "&to=" + from)).andReturn().getResponse().getContentAsString());
        assertThat(freed.toString()).contains(slot);
        assertThat(mvc.perform(post("/api/public/booking/" + pid + "/book").contentType("application/json").content(body.replace("priya@", "sam@").replace("Priya", ""))).andReturn().getResponse().getStatus()).as("name needed").isEqualTo(400);
        assertThat(call(get(S + "/calendar.ics"), ownerToken(), workspaceId, null).getResponse().getContentAsString()).contains("BEGIN:VCALENDAR").doesNotContain("VEVENT");
    }

    @Test void roomsCannotBeReservedTwiceAtTheSameTimeAndOnlyManagersAddThem() throws Exception {
        member(post(S + "/resources"), "{\"name\":\"Room A\"}", 403);
        String rid = owner(post(S + "/resources"), "{\"name\":\"Room A\",\"kind\":\"ROOM\",\"capacity\":8}", 201).get("id").asText();
        owner(post(S + "/resources"), "{\"name\":\"room a\"}", 409);
        owner(post(S + "/resources"), "{\"name\":\"X\",\"kind\":\"CAR\"}", 400);
        Instant start = Instant.now().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        String b1 = "{\"start\":\"" + start + "\",\"end\":\"" + start.plusSeconds(3600) + "\",\"purpose\":\"Planning\"}";
        owner(post(S + "/resources/" + rid + "/reservations"), b1, 201);
        assertThat(member(post(S + "/resources/" + rid + "/reservations"), "{\"start\":\"" + start.plusSeconds(1800) + "\",\"end\":\"" + start.plusSeconds(5400) + "\"}", 409).get("code").asText()).isEqualTo("SLOT_TAKEN");
        member(post(S + "/resources/" + rid + "/reservations"), "{\"start\":\"" + start.plusSeconds(3600) + "\",\"end\":\"" + start.plusSeconds(7200) + "\"}", 201);
        owner(post(S + "/resources/" + rid + "/reservations"), "{\"start\":\"" + start.plusSeconds(100000) + "\",\"end\":\"" + start.plusSeconds(100100) + "\"}", 400);
        assertThat(as(otherOwnerToken(), otherWorkspaceId, post(S + "/resources/" + rid + "/reservations"), b1, 404)).isNotNull();
    }
}
