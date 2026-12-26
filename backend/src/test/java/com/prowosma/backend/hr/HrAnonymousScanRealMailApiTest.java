package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-021: the same before-and-after scan as HrCasesLinksApiTest, but with the real EmailService in the context (nothing mocks it), so anything it might write is covered too. */
class HrAnonymousScanRealMailApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;

    @Test void filingAndReplyingWriteNothingThatNamesTheReporterEvenWithTheRealMailService() throws Exception {
        for (String c : new String[]{"hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_anonymous_reports"}) mongoTemplate.remove(new Query(), c);
        var hire = post("/api/hr/employees").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstName\":\"Me\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2026-01-05\"}");
        String empId = om.readTree(mvc.perform(hire).andReturn().getResponse().getContentAsString()).get("id").asText();
        List<String> markers = List.of(memberEmail, empId);
        Map<String, Integer> before = occurrences(markers);
        String body = om.readTree(mvc.perform(post("/api/hr/anonymous-reports").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"category\":\"Conduct\",\"subject\":\"Subject\",\"description\":\"Details\"}")).andReturn().getResponse().getContentAsString()).get("code").asText();
        mvc.perform(post("/api/hr/anonymous-reports/reply").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + body + "\",\"text\":\"More\"}")).andReturn();
        Map<String, Integer> after = occurrences(markers);
        after.keySet().removeIf(k -> k.startsWith("rate_limit_windows:")); before.keySet().removeIf(k -> k.startsWith("rate_limit_windows:"));
        assertThat(after).isEqualTo(before);
        assertThat(mongoTemplate.getCollection("hr_anonymous_reports").countDocuments()).isEqualTo(1);
    }

    Map<String, Integer> occurrences(List<String> markers) {
        Map<String, Integer> out = new TreeMap<>();
        for (String coll : mongoTemplate.getCollectionNames()) {
            for (org.bson.Document d : mongoTemplate.getCollection(coll).find()) {
                String text = d.toJson().toLowerCase(Locale.ROOT);
                for (String m : markers) { int i = 0, n = 0; while ((i = text.indexOf(m.toLowerCase(Locale.ROOT), i)) >= 0) { n++; i += m.length(); } if (n > 0) out.merge(coll + ":" + m, n, Integer::sum); }
            }
        }
        return out;
    }
}
