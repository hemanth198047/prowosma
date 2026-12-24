package com.prowosma.backend.board;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** BRD-010: elements with conflict detection and locks, connectors, comments, dot voting, version restore, templates, export and who may edit. */
class BoardApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String B = "/api/board/boards";
    String base;

    @BeforeEach void clean() throws Exception {
        for (var name : mongoTemplate.getDb().listCollectionNames()) if (name.startsWith("brd_") || name.startsWith("board")) mongoTemplate.remove(new Query(), name);
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    String code(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    String board(String extra) throws Exception { return owner(post(B), "{\"title\":\"Retro\"" + (extra.isEmpty() ? "" : "," + extra) + "}", 201).get("id").asText(); }
    String sticky(String id, String text) throws Exception { return owner(post(B + "/" + id + "/elements"), "{\"type\":\"STICKY\",\"x\":10,\"y\":20,\"text\":\"" + text + "\"}", 201).get("id").asText(); }

    @Test void elementsAreValidatedStaleEditsAreRefusedAndLockedOnesCannotChange() throws Exception {
        String id = board("");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"BANANA\",\"x\":1,\"y\":1}"))).isNotBlank();
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"STICKY\",\"x\":\"far\",\"y\":1}"))).isEqualTo("INVALID_NUMBER");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"STICKY\",\"x\":1,\"y\":1,\"color\":\"red\"}"))).isEqualTo("INVALID_COLOR");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"FREEHAND\",\"x\":1,\"y\":1,\"points\":[[1,1]]}"))).isEqualTo("INVALID_DRAWING");
        JsonNode e = owner(post(B + "/" + id + "/elements"), "{\"type\":\"STICKY\",\"x\":10,\"y\":20,\"text\":\"Idea\",\"color\":\"#fef08a\"}", 201);
        String eid = e.get("id").asText(); long rev = e.get("rev").asLong();
        JsonNode moved = owner(patch(B + "/" + id + "/elements/" + eid), "{\"x\":50,\"baseRev\":" + rev + "}", 200);
        assertThat(code(call(patch(B + "/" + id + "/elements/" + eid), ownerToken(), "{\"x\":60,\"baseRev\":" + rev + "}"))).as("someone changed it since").isEqualTo("STALE");
        long now = moved.get("rev").asLong();
        owner(patch(B + "/" + id + "/elements/" + eid), "{\"locked\":true,\"baseRev\":" + now + "}", 200);
        long locked = owner(get(B + "/" + id), null, 200).get("elements").get(0).get("rev").asLong();
        assertThat(code(call(patch(B + "/" + id + "/elements/" + eid), ownerToken(), "{\"x\":70,\"baseRev\":" + locked + "}"))).isEqualTo("LOCKED");
        assertThat(code(call(delete(B + "/" + id + "/elements/" + eid), ownerToken(), null))).isEqualTo("LOCKED");
    }

    @Test void connectorsJoinTwoDifferentItemsAndGoWhenAnEndIsRemoved() throws Exception {
        String id = board("");
        String a = sticky(id, "A"), b = sticky(id, "B");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"CONNECTOR\",\"x\":0,\"y\":0,\"from\":\"" + a + "\",\"to\":\"" + a + "\"}"))).isEqualTo("SELF_CONNECTOR");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"CONNECTOR\",\"x\":0,\"y\":0,\"from\":\"" + a + "\",\"to\":\"ghost\"}"))).isNotBlank();
        owner(post(B + "/" + id + "/elements"), "{\"type\":\"CONNECTOR\",\"x\":0,\"y\":0,\"from\":\"" + a + "\",\"to\":\"" + b + "\"}", 201);
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).hasSize(3);
        owner(delete(B + "/" + id + "/elements/" + a), null, 200);
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).as("the note and its connector are gone").hasSize(1);
    }

    @Test void dotVotingGivesEachPersonTheirDotsAndShowsTotalsOnlyAfterItStops() throws Exception {
        String id = board("");
        String a = sticky(id, "A"), b = sticky(id, "B");
        assertThat(code(call(post(B + "/" + id + "/vote"), ownerToken(), "{\"elementId\":\"" + a + "\"}"))).isEqualTo("NOT_OPEN");
        assertThat(code(call(post(B + "/" + id + "/voting"), ownerToken(), "{\"action\":\"STOP\"}"))).isEqualTo("NOT_OPEN");
        assertThat(code(call(post(B + "/" + id + "/voting"), ownerToken(), "{\"action\":\"START\",\"dots\":99}"))).isEqualTo("INVALID_DOTS");
        owner(post(B + "/" + id + "/voting"), "{\"action\":\"START\",\"dots\":2}", 200);
        owner(post(B + "/" + id + "/vote"), "{\"elementId\":\"" + a + "\"}", 200);
        JsonNode second = owner(post(B + "/" + id + "/vote"), "{\"elementId\":\"" + a + "\"}", 200);
        assertThat(second.get("used").asInt()).isEqualTo(2);
        assertThat(second.has("totals")).as("hidden while open").isFalse();
        assertThat(code(call(post(B + "/" + id + "/vote"), ownerToken(), "{\"elementId\":\"" + b + "\"}"))).isEqualTo("OUT_OF_DOTS");
        JsonNode stopped = owner(post(B + "/" + id + "/voting"), "{\"action\":\"STOP\"}", 200);
        assertThat(stopped.get("totals").get(a).asInt()).isEqualTo(2);
    }

    @Test void aSavedVersionCanBeRestoredAndTheRestoreCanItselfBeUndone() throws Exception {
        String id = board("");
        sticky(id, "Keep");
        owner(post(B + "/" + id + "/versions"), "{\"label\":\"Before workshop\"}", 200);
        String extra = sticky(id, "Remove me later");
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).hasSize(2);
        String sid = owner(get(B + "/" + id + "/versions"), null, 200).get(0).get("id").asText();
        JsonNode restored = owner(post(B + "/" + id + "/versions/" + sid + "/restore"), null, 200);
        assertThat(restored.get("elements")).hasSize(1);
        assertThat(owner(get(B + "/" + id + "/versions"), null, 200)).as("the state before restoring was saved too").hasSize(2);
        assertThat(raw(call(get(B + "/" + id + "/export"), ownerToken(), null))).contains("prowosma-board-v1");
        assertThat(extra).isNotBlank();
    }

    @Test void commentsTemplatesEditorsAndOtherWorkspacesAreRespected() throws Exception {
        String tpl = board("\"template\":\"RETRO\"");
        String id = board("");
        String e = sticky(id, "Note");
        assertThat(code(call(post(B + "/" + id + "/elements/" + e + "/comments"), ownerToken(), "{\"text\":\"\"}"))).isNotBlank();
        owner(post(B + "/" + id + "/elements/" + e + "/comments"), "{\"text\":\"Good point\"}", 200);
        assertThat(owner(get(B + "/" + id + "/comments"), null, 200)).hasSize(1);
        // a board closed to open editing can be seen but not changed by someone who isn't an editor
        owner(put(B + "/" + id), "{\"openEdit\":false}", 200);
        assertThat(st(call(post(B + "/" + id + "/elements"), memberToken(), "{\"type\":\"STICKY\",\"x\":1,\"y\":1,\"text\":\"x\"}"))).isEqualTo(403);
        assertThat(st(call(get(B + "/" + id), memberToken(), null))).isEqualTo(200);
        owner(put(B + "/" + id), "{\"editors\":[\"" + memberEmail + "\"]}", 200);
        assertThat(st(call(post(B + "/" + id + "/elements"), memberToken(), "{\"type\":\"STICKY\",\"x\":1,\"y\":1,\"text\":\"x\"}"))).isEqualTo(201);
        assertThat(st(call(put(B + "/" + id), memberToken(), "{\"title\":\"Hijack\"}"))).as("settings are for the owner or a manager").isEqualTo(403);
        MvcResult other = mvc.perform(get(B + "/" + id).header("Authorization", authHeader(otherOwnerToken())).header("X-Workspace-Id", otherWorkspaceId)).andReturn();
        assertThat(st(other)).isEqualTo(404);
        assertThat(tpl).isNotBlank();
    }
}
