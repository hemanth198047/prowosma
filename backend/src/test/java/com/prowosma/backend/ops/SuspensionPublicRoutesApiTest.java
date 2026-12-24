package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SAAS-010: a suspended workspace stops serving its public pages too, says nothing about itself, and serves them again once reactivated. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com")
class SuspensionPublicRoutesApiTest extends OpsApiTestBase {
    @AfterEach void reopen() { mongoTemplate.remove(new Query(), "platform_tenants"); }

    int status(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) throws Exception { return mvc.perform(b).andReturn().getResponse().getStatus(); }
    void setStatus(String st) throws Exception { owner(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"" + st + "\",\"reason\":\"Unpaid invoices\"}", 200); }

    @Test void publicFormsAndBookingPagesGoQuietWhileSuspended() throws Exception {
        String id = owner(post("/api/forms"), "{\"title\":\"Contact\",\"visibility\":\"PUBLIC\",\"pages\":[{\"fields\":[{\"id\":\"n\",\"type\":\"TEXT\",\"label\":\"Name\"}]}]}", 201).get("id").asText();
        String key = owner(post("/api/forms/" + id + "/publish"), null, 200).get("key").asText();
        String host = memberEmail;
        JsonNode t = owner(post("/api/schedule/types"), "{\"name\":\"Intro call\",\"durationMin\":30,\"bufferMin\":0,\"minNoticeHours\":0,\"maxDaysAhead\":30,\"hosts\":[\"" + host + "\"]}", 201);
        String pid = t.get("publicId").asText();
        assertThat(status(get("/api/public/forms/" + key))).isEqualTo(200);
        assertThat(status(get("/api/public/booking/" + pid))).isEqualTo(200);

        setStatus("SUSPENDED");
        assertThat(status(get("/api/public/forms/" + key))).as("form view").isEqualTo(423);
        assertThat(status(post("/api/public/forms/" + key + "/submit").contentType(MediaType.APPLICATION_JSON).content("{\"answers\":{\"n\":\"Asha\"}}"))).as("form submit").isEqualTo(423);
        assertThat(status(get("/api/public/booking/" + pid))).as("booking page").isEqualTo(423);
        assertThat(mvc.perform(get("/api/public/forms/" + key)).andReturn().getResponse().getContentAsString()).as("no reason or workspace detail leaks").doesNotContain("Unpaid").doesNotContain(workspaceId);

        setStatus("ACTIVE");
        assertThat(status(get("/api/public/forms/" + key))).as("reactivation applies at once").isEqualTo(200);
        assertThat(status(get("/api/public/booking/" + pid))).isEqualTo(200);
    }
}
