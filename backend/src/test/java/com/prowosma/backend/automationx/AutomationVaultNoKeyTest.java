package com.prowosma.backend.automationx;

import com.prowosma.backend.automationx.vault.AutomationVault;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.service.ActivityLogService;
import com.prowosma.backend.service.FieldEncryptionService;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** AUT-010: with no platform encryption key the vault stores nothing rather than keeping a secret in plain text. */
class AutomationVaultNoKeyTest {
    @Test void refusesToStoreASecretWithoutTheEncryptionKey() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        AutomationVault vault = new AutomationVault(mongo, new FieldEncryptionService(""), mock(ActivityLogService.class), mock(OutboundHttp.Dns.class));
        assertThat(vault.status().get("encryptionActive")).isEqualTo(false);
        assertThatThrownBy(() -> vault.createSecret("org1", "a@b.test", Map.of("name", "Token", "value", "a-long-enough-secret"))).isInstanceOf(ResponseStatusException.class).hasMessageContaining("encryption key");
        assertThatThrownBy(() -> vault.updateSecret("org1", "a@b.test", "s1", Map.of("value", "another-long-secret"))).isInstanceOf(ResponseStatusException.class);
        verify(mongo, never()).save(any());
    }
}
