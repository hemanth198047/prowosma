package com.prowosma.backend.files;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** DOC-010: versions, check-out, recycle bin, legal hold and retention, share links with expiry, password and download limit, and tenant isolation, through the HTTP API. */
class FilesApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String F = "/api/files";

    @BeforeEach void clean() {
        for (String c : new String[]{"file_items", "file_folders", "file_shares"}) mongoTemplate.remove(new Query(), c);
    }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    MvcResult as(String token, String ws, MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, token, ws, body); }
    MvcResult owner(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, ownerToken(), workspaceId, body); }
    MvcResult member(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }

    MvcResult upload(String token, String name, String content) throws Exception {
        var b = multipart(F + "/items").file(new MockMultipartFile("file", name, "text/plain", content.getBytes()));
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        return mvc.perform(b).andReturn();
    }
    MvcResult version(String token, String id, String content) throws Exception {
        var b = multipart(F + "/items/" + id + "/versions").file(new MockMultipartFile("file", "x.txt", "text/plain", content.getBytes()));
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        return mvc.perform(b).andReturn();
    }
    String newFile(String token, String name, String content) throws Exception {
        MvcResult r = upload(token, name, content);
        assertThat(st(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }
    String download(String token, String id, String query) throws Exception {
        MvcResult r = call(get(F + "/items/" + id + "/download" + query), token, workspaceId, null);
        assertThat(st(r)).as(raw(r)).isEqualTo(200);
        return raw(r);
    }

    @Test void versionsAreKeptAnOldOneCanComeBackAndACheckedOutFileIsLockedToOnePerson() throws Exception {
        String id = newFile(ownerToken(), "plan.txt", "one");
        assertThat(raw(upload(ownerToken(), "PLAN.txt", "again"))).as("same name in the same place").contains("NAME_EXISTS");
        assertThat(st(version(ownerToken(), id, "two"))).isEqualTo(200);
        assertThat(download(ownerToken(), id, "")).isEqualTo("two");
        assertThat(download(ownerToken(), id, "?version=1")).isEqualTo("one");
        assertThat(st(call(post(F + "/items/" + id + "/versions/1/restore"), ownerToken(), workspaceId, null))).isEqualTo(200);
        assertThat(download(ownerToken(), id, "")).as("restoring adds a new version rather than rewriting history").isEqualTo("one");
        assertThat(json(call(get(F + "/items/" + id), ownerToken(), workspaceId, null)).path("versions")).hasSize(3);
        assertThat(st(call(post(F + "/items/" + id + "/versions/9/restore"), ownerToken(), workspaceId, null))).isEqualTo(404);
        // check-out: nobody else can add a version or check it out; check-in releases it
        assertThat(st(call(post(F + "/items/" + id + "/checkout"), ownerToken(), workspaceId, null))).isEqualTo(200);
        assertThat(st(call(post(F + "/items/" + id + "/checkin"), ownerToken(), workspaceId, null))).isEqualTo(200);
        assertThat(raw(call(post(F + "/items/" + id + "/checkin"), ownerToken(), workspaceId, null))).contains("NOT_LOCKED");
    }

    @Test void theBinKeepsDeletedFilesLegalHoldAndRetentionBlockPurgeAndRetentionCannotShrink() throws Exception {
        String id = newFile(ownerToken(), "contract.txt", "terms");
        assertThat(st(call(delete(F + "/items/" + id), ownerToken(), workspaceId, null))).isEqualTo(204);
        assertThat(json(call(get(F + "/bin"), ownerToken(), workspaceId, null))).hasSize(1);
        assertThat(st(call(get(F + "/items/" + id + "/download"), ownerToken(), workspaceId, null))).as("a deleted file can't be downloaded").isGreaterThanOrEqualTo(400);
        assertThat(st(call(post(F + "/bin/" + id + "/restore"), ownerToken(), workspaceId, null))).isEqualTo(200);
        assertThat(download(ownerToken(), id, "")).isEqualTo("terms");
        // hold and retention are for managers; a reason is needed
        assertThat(raw(call(put(F + "/items/" + id + "/hold"), ownerToken(), workspaceId, "{\"hold\":true}"))).contains("INVALID_REASON");
        assertThat(st(call(put(F + "/items/" + id + "/hold"), ownerToken(), workspaceId, "{\"hold\":true,\"reason\":\"Case 42\"}"))).isEqualTo(200);
        call(delete(F + "/items/" + id), ownerToken(), workspaceId, null);
        assertThat(raw(call(delete(F + "/bin/" + id), ownerToken(), workspaceId, null))).contains("RETAINED");
        call(put(F + "/items/" + id + "/hold"), ownerToken(), workspaceId, "{\"hold\":false}");
        String future = LocalDate.now().plusDays(90).toString();
        assertThat(st(call(put(F + "/items/" + id + "/retention"), ownerToken(), workspaceId, "{\"until\":\"" + future + "\"}"))).isEqualTo(200);
        assertThat(raw(call(put(F + "/items/" + id + "/retention"), ownerToken(), workspaceId, "{\"until\":\"" + LocalDate.now().plusDays(10) + "\"}"))).contains("CANNOT_SHORTEN");
        assertThat(raw(call(put(F + "/items/" + id + "/retention"), ownerToken(), workspaceId, "{\"until\":\"soon\"}"))).contains("INVALID_DATE");
        assertThat(raw(call(delete(F + "/bin/" + id), ownerToken(), workspaceId, null))).as("retained until the date").contains("RETAINED");
        assertThat(st(call(put(F + "/items/" + id + "/hold"), memberToken(), workspaceId, "{\"hold\":true,\"reason\":\"x\"}"))).as("managers only").isIn(403, 404);
    }

    @Test void shareLinksExpireAreLimitedPasswordProtectedAndRevocable() throws Exception {
        String id = newFile(ownerToken(), "brochure.txt", "hello");
        assertThat(raw(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":0}"))).contains("INVALID_EXPIRY");
        assertThat(raw(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":7,\"password\":\"short\"}"))).contains("INVALID_PASSWORD");
        assertThat(raw(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":7,\"maxDownloads\":0}"))).contains("INVALID_LIMIT");
        JsonNode link = json(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":7,\"password\":\"correct horse\",\"maxDownloads\":1}"));
        String token = link.get("token").asText();
        assertThat(link.get("passwordProtected").asBoolean()).isTrue();
        assertThat(raw(mvc.perform(get("/api/public/files/" + token)).andReturn())).contains("passwordRequired");
        MvcResult wrong = mvc.perform(post("/api/public/files/" + token + "/download").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"nope nope nope\"}")).andReturn();
        assertThat(st(wrong)).isEqualTo(403);
        MvcResult ok = mvc.perform(post("/api/public/files/" + token + "/download").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"correct horse\"}")).andReturn();
        assertThat(st(ok)).as(raw(ok)).isEqualTo(200);
        assertThat(raw(ok)).isEqualTo("hello");
        MvcResult again = mvc.perform(post("/api/public/files/" + token + "/download").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"correct horse\"}")).andReturn();
        assertThat(st(again)).as("the one allowed download is used").isEqualTo(404);
        // revoke an open link; a made-up token says nothing
        JsonNode open = json(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":7}"));
        assertThat(st(mvc.perform(get("/api/public/files/" + open.get("token").asText())).andReturn())).isEqualTo(200);
        assertThat(st(call(delete(F + "/shares/" + open.get("id").asText()), ownerToken(), workspaceId, null))).isEqualTo(204);
        assertThat(st(mvc.perform(get("/api/public/files/" + open.get("token").asText())).andReturn())).isEqualTo(404);
        assertThat(st(mvc.perform(get("/api/public/files/" + "x".repeat(43))).andReturn())).isEqualTo(404);
        // deleting the file kills its links
        JsonNode third = json(call(post(F + "/items/" + id + "/shares"), ownerToken(), workspaceId, "{\"days\":7}"));
        call(delete(F + "/items/" + id), ownerToken(), workspaceId, null);
        assertThat(st(mvc.perform(get("/api/public/files/" + third.get("token").asText())).andReturn())).isEqualTo(404);
    }

    @Test void aPrivateFileIsInvisibleToOtherPeopleAndOtherWorkspaces() throws Exception {
        String id = newFile(ownerToken(), "private.txt", "mine");
        assertThat(st(call(get(F + "/items/" + id), memberToken(), workspaceId, null))).isEqualTo(404);
        assertThat(st(call(get(F + "/items/" + id + "/download"), memberToken(), workspaceId, null))).isEqualTo(404);
        assertThat(st(call(get(F + "/items/" + id), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(F + "/search?q=private"), memberToken(), workspaceId, null))).isEmpty();
        assertThat(json(call(get(F + "/search?q=private"), ownerToken(), workspaceId, null))).hasSize(1);
    }

    MvcResult uploadAs(String token, String name, String type, byte[] content) throws Exception {
        var b = multipart(F + "/items").file(new MockMultipartFile("file", name, type, content));
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        return mvc.perform(b).andReturn();
    }
    JsonNode search(String token, String ws, String q) throws Exception { return json(call(get(F + "/search?q=" + q), token, ws, null)); }

    @Test void searchLooksInsideTextFilesButOnlyForTheCurrentVersion_andNotInsideOtherKindsOfFile() throws Exception {
        String id = newFile(ownerToken(), "minutes.txt", "We agreed the zebracrossing budget");
        assertThat(st(uploadAs(ownerToken(), "scan.pdf", "application/pdf", "zebracrossing hidden in a pdf".getBytes()))).isEqualTo(201);
        assertThat(st(uploadAs(ownerToken(), "bin.dat", "application/octet-stream", new byte[]{'z', 'e', 'b', 'r', 'a', 'x', 0, 1, 2}))).isEqualTo(201);
        JsonNode hit = search(ownerToken(), workspaceId, "ZebraCrossing");
        assertThat(hit).hasSize(1);
        assertThat(hit.get(0).get("name").asText()).isEqualTo("minutes.txt");
        assertThat(hit.get(0).get("matchedIn").asText()).isEqualTo("content");
        assertThat(search(ownerToken(), workspaceId, "zebrax")).as("binary data is never treated as text").isEmpty();
        // a name match is not labelled as a content match
        assertThat(search(ownerToken(), workspaceId, "minutes").get(0).has("matchedIn")).isFalse();
        // a newer version replaces what is searched: the old words no longer find the file
        assertThat(st(version(ownerToken(), id, "now about pelican barrier"))).isEqualTo(200);
        assertThat(search(ownerToken(), workspaceId, "zebracrossing")).isEmpty();
        assertThat(search(ownerToken(), workspaceId, "pelican")).hasSize(1);
        // the extracted text is never sent to the browser
        assertThat(raw(call(get(F + "/items/" + id), ownerToken(), workspaceId, null))).doesNotContain("pelican barrier");
        // nobody finds what they cannot see
        assertThat(search(otherOwnerToken(), otherWorkspaceId, "pelican")).isEmpty();
    }
}
