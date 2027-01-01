package com.prowosma.backend;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Any member can read which modules are switched off; only an admin can change them. */
class FeatureSwitchApiTest extends ProwosmaTestBase {
    @Test void aMemberSeesWhatAnAdminSwitchedOff() throws Exception {
        mvc.perform(post("/api/admin/features").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"key\":\"manufacturing\",\"enabled\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/features/switches").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.flags.manufacturing").value(false));
    }
    @Test void itNeedsASignIn() throws Exception {
        mvc.perform(get("/api/features/switches")).andExpect(status().is4xxClientError());
    }
    @Test void theProjectsPresetSwitchesBusinessModulesOffAndAllBringsThemBack_adminOnly() throws Exception {
        mvc.perform(post("/api/admin/features/preset").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"preset\":\"PROJECTS\"}")).andExpect(status().is4xxClientError());
        mvc.perform(post("/api/admin/features/preset").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"preset\":\"NOPE\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/features/preset").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"preset\":\"PROJECTS\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/features/switches").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId))
                .andExpect(jsonPath("$.flags.crm").value(false)).andExpect(jsonPath("$.flags.manufacturing").value(false)).andExpect(jsonPath("$.flags.ai_assistant").doesNotExist());
        mvc.perform(post("/api/admin/features/preset").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"preset\":\"ALL\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/features/switches").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId)).andExpect(jsonPath("$.flags.crm").value(true));
    }
}
