package com.prowosma.backend.board;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** BRD-010 phase 1: the live switch, nudges, cursors and presence, replay-safe offline edits, races, resync, automatic versions and real images. In-memory database, no real socket. */
class BoardLiveApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @Autowired BoardLive live;
    @MockitoSpyBean SimpMessagingTemplate template;
    static final String B = "/api/board/boards", L = "/api/board/live";

    @BeforeEach void clean() {
        for (var name : mongoTemplate.getDb().listCollectionNames()) if (name.startsWith("brd_") || name.startsWith("board")) mongoTemplate.remove(new Query(), name);
        Mockito.clearInvocations(template);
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
    String board() throws Exception { return owner(post(B), "{\"title\":\"Live\"}", 201).get("id").asText(); }
    JsonNode add(String id, String extra) throws Exception { return owner(post(B + "/" + id + "/elements"), "{\"type\":\"STICKY\",\"x\":10,\"y\":20,\"text\":\"n\"" + extra + "}", 201); }
    String org() { return workspaceId; }

    @Test void liveIsOffUntilAManagerSwitchesItOnAndNothingIsPushedWhileOff() throws Exception {
        assertThat(owner(get(L), null, 200).get("enabled").asBoolean()).isFalse();
        String id = board();
        assertThat(owner(get(B + "/" + id), null, 200).get("live").asBoolean()).isFalse();
        add(id, "");
        verify(template, never()).convertAndSend(eq("/topic/board/" + id), any(Object.class));
        assertThat(st(call(put(L), memberToken(), "{\"enabled\":true}"))).as("only a manager switches it").isEqualTo(403);
        assertThat(owner(put(L), "{\"enabled\":true}", 200).get("enabled").asBoolean()).isTrue();
        assertThat(owner(get(B + "/" + id), null, 200).get("live").asBoolean()).isTrue();
        assertThat(st(call(get(L), memberToken(), null))).as("anyone can see whether it is on").isEqualTo(200);
        assertThat(mongoTemplate.getCollection("ops_audit").countDocuments(new org.bson.Document("action", "LIVE_ON"))).isEqualTo(1);
    }

    @Test @SuppressWarnings("unchecked") void everySavedChangeSendsAContentFreeNudgeAfterItIsSaved() throws Exception {
        owner(put(L), "{\"enabled\":true}", 200);
        String id = board();
        JsonNode e = add(id, "");
        ArgumentCaptor<Object> msg = ArgumentCaptor.forClass(Object.class);
        verify(template, atLeastOnce()).convertAndSend(eq("/topic/board/" + id), msg.capture());
        Map<String, Object> m = (Map<String, Object>) msg.getValue();
        assertThat(m.get("type")).isEqualTo("CHANGED");
        assertThat(((Number) m.get("rev")).longValue()).isEqualTo(e.get("rev").asLong());
        assertThat(m.keySet()).as("no board content on the socket").containsExactlyInAnyOrder("type", "rev", "by");
        Mockito.clearInvocations(template);
        owner(patch(B + "/" + id + "/elements/" + e.get("id").asText()), "{\"x\":99,\"baseRev\":" + e.get("rev").asLong() + "}", 200);
        owner(delete(B + "/" + id + "/elements/" + e.get("id").asText()), null, 200);
        verify(template, times(2)).convertAndSend(eq("/topic/board/" + id), any(Object.class));
        // a failed change sends nothing
        Mockito.clearInvocations(template);
        assertThat(st(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"BANANA\",\"x\":1,\"y\":1}"))).isEqualTo(400);
        verify(template, never()).convertAndSend(eq("/topic/board/" + id), any(Object.class));
    }

    @Test @SuppressWarnings("unchecked") void cursorsAndPresenceAreRelayedWithTheConnectionsIdentityCheckedThrottledAndOnlyWhenLive() throws Exception {
        String id = board();
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 5, "y", 6))).as("off").isFalse();
        owner(put(L), "{\"enabled\":true}", 200);
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 5, "y", 6))).isTrue();
        ArgumentCaptor<Object> msg = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq("/topic/board/" + id), msg.capture());
        Map<String, Object> m = (Map<String, Object>) msg.getValue();
        assertThat(m.get("who")).as("taken from the connection").isEqualTo("ann@corp.test");
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 7, "y", 8))).as("too soon after the last one").isFalse();
        assertThat(live.cursor("bob@corp.test", id, Map.of("x", 7, "y", 8))).as("another person is not throttled by ann").isTrue();
        Thread.sleep(BoardLive.CURSOR_GAP_MS + 30);
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 7, "y", 8))).isTrue();
        Thread.sleep(BoardLive.CURSOR_GAP_MS + 30);
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", "far", "y", 8))).as("not a number").isFalse();
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 9_999_999, "y", 8))).as("off the board").isFalse();
        assertThat(live.cursor(null, id, Map.of("x", 1, "y", 1))).as("no identity").isFalse();
        assertThat(live.presence("ann@corp.test", id, Map.of("state", "JOIN"))).isTrue();
        assertThat(live.presence("ann@corp.test", id, Map.of("state", "BEAT"))).as("heartbeat too soon").isFalse();
        assertThat(live.presence("ann@corp.test", id, Map.of("state", "LEAVE"))).as("leaving is never held back").isTrue();
        assertThat(live.presence("ann@corp.test", id, Map.of("state", "HACK"))).isFalse();
        assertThat(live.cursor("ann@corp.test", "no-such-board", Map.of("x", 1, "y", 1))).isFalse();
        owner(put(L), "{\"enabled\":false}", 200);
        Thread.sleep(BoardLive.CURSOR_GAP_MS + 30);
        assertThat(live.cursor("ann@corp.test", id, Map.of("x", 5, "y", 6))).as("switched off again").isFalse();
    }

    @Test void sendingTheSameNewItemAgainAfterAnOfflineGapMakesNoDuplicateEvenWhenSentAtOnce() throws Exception {
        String id = board();
        String body = "{\"type\":\"STICKY\",\"x\":1,\"y\":2,\"text\":\"typed offline\",\"opId\":\"op-offline-0001\"}";
        JsonNode first = owner(post(B + "/" + id + "/elements"), body, 201);
        JsonNode again = owner(post(B + "/" + id + "/elements"), body, 201);
        assertThat(again.get("id").asText()).isEqualTo(first.get("id").asText());
        assertThat(again.get("replayed").asBoolean()).isTrue();
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).hasSize(1);
        // many copies racing
        String racing = "{\"type\":\"STICKY\",\"x\":1,\"y\":2,\"text\":\"race\",\"opId\":\"op-race-000002\"}";
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) fs.add(pool.submit(() -> st(call(post(B + "/" + id + "/elements"), ownerToken(), racing))));
        for (Future<Integer> f : fs) assertThat(f.get(30, TimeUnit.SECONDS)).isEqualTo(201);
        pool.shutdown();
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).as("one for the first, one for the race").hasSize(2);
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"STICKY\",\"x\":1,\"y\":2,\"opId\":\"short\"}"))).isEqualTo("INVALID_OPERATION");
        // the same operation id from a different person is a different item
        String other = "{\"type\":\"STICKY\",\"x\":1,\"y\":2,\"text\":\"theirs\",\"opId\":\"op-offline-0001\"}";
        assertThat(st(call(post(B + "/" + id + "/elements"), memberToken(), other))).isEqualTo(201);
        assertThat(owner(get(B + "/" + id), null, 200).get("elements")).hasSize(3);
    }

    @Test void twoPeopleChangingTheSameItemAtOnceCannotBothWinAndTheLoserIsToldToReload() throws Exception {
        String id = board();
        JsonNode e = add(id, "");
        String eid = e.get("id").asText(); long rev = e.get("rev").asLong();
        for (int round = 0; round < 3; round++) {
            JsonNode cur = owner(get(B + "/" + id), null, 200).get("elements").get(0);
            long base = cur.get("rev").asLong();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            Callable<MvcResult> a = () -> call(patch(B + "/" + id + "/elements/" + eid), ownerToken(), "{\"x\":111,\"baseRev\":" + base + "}");
            Callable<MvcResult> b = () -> call(patch(B + "/" + id + "/elements/" + eid), memberToken(), "{\"x\":222,\"baseRev\":" + base + "}");
            List<Future<MvcResult>> rs = pool.invokeAll(List.of(a, b));
            pool.shutdown();
            int ok = 0, stale = 0;
            for (Future<MvcResult> f : rs) { MvcResult r = f.get(); if (st(r) == 200) ok++; else if (st(r) == 409 && "STALE".equals(code(r))) { stale++; assertThat(json(r).has("current")).as("the loser gets the winner's version").isTrue(); } }
            assertThat(ok).as("exactly one change wins").isEqualTo(1);
            assertThat(stale).isEqualTo(1);
        }
        assertThat(rev).isPositive();
    }

    @Test void aBrowserThatWasOfflineCatchesUpWithEditsAndDeletionsAndAnImpossibleOrHugeGapMeansStartAgain() throws Exception {
        String id = board();
        JsonNode a = add(id, ""), b = add(id, "");
        long seen = owner(get(B + "/" + id + "/changes?since=0"), null, 200).get("rev").asLong();
        // while "offline": one edited, one deleted, one new
        owner(patch(B + "/" + id + "/elements/" + a.get("id").asText()), "{\"x\":500,\"baseRev\":" + a.get("rev").asLong() + "}", 200);
        owner(delete(B + "/" + id + "/elements/" + b.get("id").asText()), null, 200);
        String c = add(id, "").get("id").asText();
        JsonNode catchUp = owner(get(B + "/" + id + "/changes?since=" + seen), null, 200);
        assertThat(catchUp.has("resync")).isFalse();
        Map<String, Boolean> deleted = new HashMap<>();
        for (JsonNode e : catchUp.get("elements")) deleted.put(e.get("id").asText(), e.path("deleted").asBoolean());
        assertThat(deleted).containsEntry(a.get("id").asText(), false).containsEntry(b.get("id").asText(), true).containsEntry(c, false);
        // a revision the board never reached (for instance a stale tab after a restore elsewhere)
        JsonNode ahead = owner(get(B + "/" + id + "/changes?since=999999"), null, 200);
        assertThat(ahead.get("resync").asBoolean()).isTrue();
        assertThat(ahead.get("elements")).hasSize(2);
        // far too much missed to send as a patch
        long top = ahead.get("rev").asLong();
        for (int i = 0; i < 2001; i++) mongoTemplate.getCollection("brd_elements").insertOne(new org.bson.Document("_id", "bulk" + i).append("organizationId", workspaceId).append("boardId", id).append("type", "STICKY").append("x", 1.0).append("y", 1.0).append("w", 160.0).append("h", 120.0).append("deleted", false).append("layer", 0).append("rev", top + 1 + i));
        mongoTemplate.getCollection("brd_boards").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("rev", top + 2001)));
        assertThat(owner(get(B + "/" + id + "/changes?since=" + top), null, 200).get("resync").asBoolean()).isTrue();
    }

    @Test void anAutomaticSavedVersionIsKeptEveryHundredChangesAndOnlyTheLatestTwentyAreKept() throws Exception {
        String id = board();
        for (int i = 0; i < 99; i++) mongoTemplate.getCollection("brd_elements").insertOne(new org.bson.Document("_id", "pre" + i).append("organizationId", workspaceId).append("boardId", id).append("type", "STICKY").append("deleted", false).append("rev", (long) i).append("layer", 0).append("x", 1.0).append("y", 1.0));
        mongoTemplate.getCollection("brd_boards").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("rev", 99L)));
        add(id, ""); // revision 100
        JsonNode versions = owner(get(B + "/" + id + "/versions"), null, 200);
        assertThat(versions).hasSize(1);
        assertThat(versions.get(0).get("auto").asBoolean()).isTrue();
        assertThat(versions.get(0).get("label").asText()).isEqualTo("Automatic save");
        add(id, ""); add(id, "");
        assertThat(owner(get(B + "/" + id + "/versions"), null, 200)).as("not again until another hundred").hasSize(1);
        // pruning: pretend 25 automatic versions already exist
        for (int i = 0; i < 25; i++) mongoTemplate.getCollection("brd_snapshots").insertOne(new org.bson.Document("_id", "old" + i).append("organizationId", workspaceId).append("boardId", id).append("label", "Automatic save").append("auto", true).append("count", 0).append("createdAt", new Date(1_000_000L + i)).append("createdBy", "x"));
        mongoTemplate.getCollection("brd_boards").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("rev", 199L).append("lastAutoRev", 100L)));
        add(id, ""); // revision 200
        assertThat(mongoTemplate.getCollection("brd_snapshots").countDocuments(new org.bson.Document("boardId", id).append("auto", true))).isEqualTo(20);
        // a manual save is never removed by pruning
        owner(post(B + "/" + id + "/versions"), "{\"label\":\"Mine\"}", 200);
        assertThat(mongoTemplate.getCollection("brd_snapshots").countDocuments(new org.bson.Document("boardId", id).append("label", "Mine"))).isEqualTo(1);
    }

    @Test void anImageItemNeedsAPictureThePersonCanSeeAndEveryoneOnTheBoardSeesIt() throws Exception {
        String id = board();
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        MvcResult up = mvc.perform(multipart("/api/files/items").file(new MockMultipartFile("file", "logo.png", "image/png", png)).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(st(up)).as(raw(up)).isEqualTo(201);
        String fid = json(up).get("id").asText();
        MvcResult txt = mvc.perform(multipart("/api/files/items").file(new MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes())).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        String tid = json(txt).get("id").asText();
        JsonNode img = owner(post(B + "/" + id + "/elements"), "{\"type\":\"IMAGE\",\"x\":1,\"y\":1,\"w\":200,\"h\":100,\"fileId\":\"" + fid + "\"}", 201);
        String eid = img.get("id").asText();
        assertThat(img.get("fileId").asText()).isEqualTo(fid);
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"IMAGE\",\"x\":1,\"y\":1,\"fileId\":\"" + tid + "\"}"))).isEqualTo("NOT_AN_IMAGE");
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"IMAGE\",\"x\":1,\"y\":1,\"fileId\":\"ghost\"}"))).isEqualTo("FILE_NOT_FOUND");
        // a colleague cannot put the owner's private file onto a board...
        assertThat(code(call(post(B + "/" + id + "/elements"), memberToken(), "{\"type\":\"IMAGE\",\"x\":1,\"y\":1,\"fileId\":\"" + fid + "\"}"))).isEqualTo("FILE_NOT_FOUND");
        // ...but once the owner has placed it, everyone who can open the board sees the picture, through the board
        MvcResult asMember = call(get(B + "/" + id + "/elements/" + eid + "/image"), memberToken(), null);
        assertThat(st(asMember)).isEqualTo(200);
        assertThat(asMember.getResponse().getContentType()).isEqualTo("image/png");
        assertThat(asMember.getResponse().getContentAsByteArray()).isEqualTo(png);
        assertThat(st(call(get("/api/files/items/" + fid + "/download"), memberToken(), null))).as("the file itself stays private").isIn(403, 404);
        // not across workspaces
        assertThat(st(mvc.perform(get(B + "/" + id + "/elements/" + eid + "/image").header("Authorization", authHeader(otherOwnerToken())).header("X-Workspace-Id", otherWorkspaceId)).andReturn())).isEqualTo(404);
        // an image item that never passed the placement check (older boards) is not served
        mongoTemplate.getCollection("brd_elements").updateOne(new org.bson.Document("_id", eid), new org.bson.Document("$unset", new org.bson.Document("picOk", "")));
        assertThat(st(call(get(B + "/" + id + "/elements/" + eid + "/image"), memberToken(), null))).isEqualTo(404);
        mongoTemplate.getCollection("brd_elements").updateOne(new org.bson.Document("_id", eid), new org.bson.Document("$set", new org.bson.Document("picOk", true)));
        assertThat(st(call(get(B + "/" + id + "/elements/" + eid + "/image"), memberToken(), null))).isEqualTo(200);
        // an item that isn't a picture, or belongs to another board, is not a way to read files
        String note = add(id, "").get("id").asText();
        assertThat(st(call(get(B + "/" + id + "/elements/" + note + "/image"), memberToken(), null))).isEqualTo(404);
        assertThat(st(call(get(B + "/" + board() + "/elements/" + eid + "/image"), memberToken(), null))).isEqualTo(404);
        // a picture in the bin is no longer served
        assertThat(st(call(delete("/api/files/items/" + fid), ownerToken(), null))).isEqualTo(204);
        assertThat(st(call(get(B + "/" + id + "/elements/" + eid + "/image"), memberToken(), null))).isEqualTo(404);
        assertThat(code(call(post(B + "/" + id + "/elements"), ownerToken(), "{\"type\":\"IMAGE\",\"x\":1,\"y\":1,\"fileId\":\"" + fid + "\"}"))).isEqualTo("FILE_NOT_FOUND");
    }

    @Test void aChangeSavedAfterALaterOneIsStillPickedUpByBrowsersThatAlreadyMovedOn() throws Exception {
        String id = board();
        add(id, ""); add(id, "");
        long top = owner(get(B + "/" + id + "/changes?since=0"), null, 200).get("rev").asLong();
        // a slow writer took revision top-1... and saved after others had already moved to higher revisions: simulate a late arrival below the browser's position
        long late = Math.max(1, top + 5 - 20);
        mongoTemplate.getCollection("brd_elements").insertOne(new org.bson.Document("_id", "late").append("organizationId", workspaceId).append("boardId", id).append("type", "STICKY").append("x", 1.0).append("y", 1.0).append("w", 160.0).append("h", 120.0).append("deleted", false).append("layer", 0).append("rev", late));
        mongoTemplate.getCollection("brd_boards").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("rev", top + 5)));
        JsonNode c = owner(get(B + "/" + id + "/changes?since=" + (top + 5)), null, 200);
        List<String> ids = new ArrayList<>(); for (JsonNode e : c.get("elements")) ids.add(e.get("id").asText());
        assertThat(ids).as("a browser at the latest revision still gets the late arrival").contains("late");
        assertThat(owner(get(B + "/" + id + "/changes?since=" + (top + 5 + BoardService.OVERLAP + 50)), null, 200).path("resync").asBoolean()).as("a browser beyond the board is told to start again").isTrue();
    }
}
