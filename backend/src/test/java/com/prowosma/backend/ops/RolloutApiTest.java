package com.prowosma.backend.ops;

import com.prowosma.backend.config.TenantGate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SAAS-010: releasing a module to a share of workspaces. Stable per workspace, only ever adds workspaces as the share rises, platform owners only. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com")
class RolloutApiTest extends OpsApiTestBase {
    @AfterEach void reset() { mongoTemplate.remove(new Query(), "platform_rollouts"); TenantGate.forgetRollouts(); }

    @Test void theSameWorkspaceAlwaysGetsTheSameAnswerAndRaisingTheShareOnlyAddsWorkspaces() {
        int in50 = 0;
        for (int i = 0; i < 1000; i++) {
            String ws = "workspace-" + i; int b = TenantGate.bucket(ws, "forms");
            assertThat(TenantGate.bucket(ws, "forms")).isEqualTo(b);
            assertThat(b).isBetween(0, 99);
            if (b < 50) in50++;
            if (b < 20) assertThat(b < 50).as("in at 20% means in at 50%").isTrue();
        }
        assertThat(in50).as("about half of 1000 workspaces at 50%").isBetween(400, 600);
    }

    @Test void zeroPercentSwitchesTheModuleOffAndHundredRestoresIt() throws Exception {
        owner(get("/api/forms"), null, 200);
        member(post("/api/platform/rollouts"), "{\"module\":\"forms\",\"percent\":0}", 403);
        assertThat(code(owner(post("/api/platform/rollouts"), "{\"module\":\"nope\",\"percent\":10}", 400))).isEqualTo("UNKNOWN_MODULE");
        assertThat(code(owner(post("/api/platform/rollouts"), "{\"module\":\"forms\",\"percent\":101}", 400))).isEqualTo("INVALID_PERCENT");
        assertThat(code(owner(post("/api/platform/rollouts"), "{\"module\":\"forms\",\"percent\":\"x\"}", 400))).isEqualTo("INVALID_PERCENT");
        owner(post("/api/platform/rollouts"), "{\"module\":\"forms\",\"percent\":0}", 200);
        assertThat(code(owner(get("/api/forms"), null, 404))).isEqualTo("FEATURE_DISABLED");
        owner(get("/api/inventory/items"), null, 200);                                 // other modules are not touched
        assertThat(owner(get("/api/platform/rollouts"), null, 200).toString()).contains("\"module\":\"forms\"").contains("\"percent\":0");
        owner(post("/api/platform/rollouts"), "{\"module\":\"forms\",\"percent\":100}", 200);
        owner(get("/api/forms"), null, 200);
        assertThat(owner(get("/api/platform/audit"), null, 200).toString()).contains("ROLLOUT_SET");
    }
}
