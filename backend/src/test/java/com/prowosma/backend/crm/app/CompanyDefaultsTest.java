package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.support.SupportAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Company starter settings. In-memory database only; nothing is sent and no provider is contacted. */
class CompanyDefaultsTest extends ProwosmaTestBase {
    @Autowired CompanyDefaults defaults;
    @Autowired CrmEmailing emailing;
    @Autowired SupportAdmin support;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx admin;

    @BeforeEach void clean() {
        for (String c : new String[]{"crm_company_defaults", "crm_email_settings", "crm_support_config"}) mongoTemplate.dropCollection(c);
        admin = new CrmContext.Ctx(workspaceId, "system", CrmRole.CRM_ADMIN);
    }

    @Test void theDailyLimitStartsAt200() { assertThat(emailing.settings(workspaceId).getDailyCap()).isEqualTo(200); }

    @Test void theReminderGapIsThreeDaysUntilChanged() {
        assertThat(defaults.reminderGap(workspaceId).toHours()).isEqualTo(72);
        defaults.save(admin, Map.of("reminderGapHours", 24));
        assertThat(defaults.reminderGap(workspaceId).toHours()).isEqualTo(24);
        assertThatThrownBy(() -> defaults.save(admin, Map.of("reminderGapHours", 0))).isInstanceOf(CrmException.class);
    }

    @SuppressWarnings("unchecked") @Test void starterSettingsFillOnlyWhatIsEmpty() {
        Map<String, Object> first = defaults.applyStarter(admin);
        assertThat((List<String>) first.get("applied")).contains("E-mail footer", "Support chat hours", "Reminder gap");
        assertThat(emailing.settings(workspaceId).getPostalAddress()).isEqualTo("wilmarcs@gmail.com");
        assertThat(support.config(workspaceId).getChatHours().getZone()).isEqualTo("Asia/Kolkata");
        assertThat(support.config(workspaceId).getChatHours().getDays()).containsExactly(1, 2, 3, 4, 5);
        @SuppressWarnings("unchecked") Map<String, String> p = (Map<String, String>) first.get("providers");
        assertThat(p).containsEntry("payments", "STRIPE").containsEntry("messaging", "WHATSAPP");
        // a second run changes nothing, and a value an admin chose is never overwritten
        emailing.saveSettings(admin, Map.of("postalAddress", "12 Main Road, Bengaluru"));
        Map<String, Object> second = defaults.applyStarter(admin);
        assertThat((List<?>) second.get("applied")).isEmpty();
        assertThat(emailing.settings(workspaceId).getPostalAddress()).isEqualTo("12 Main Road, Bengaluru");
    }

    @Test void providerChoicesAreCheckedAndOnlyRecorded() {
        defaults.save(admin, Map.of("providers", Map.of("payments", "stripe")));
        assertThat(defaults.view(admin).get("providers")).isEqualTo(Map.of("payments", "STRIPE"));
        assertThat((String) defaults.view(admin).get("providerNote")).contains("No Stripe").contains("recorded");
        assertThatThrownBy(() -> defaults.save(admin, Map.of("providers", Map.of("payments", "PAYPAL")))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> defaults.save(admin, Map.of("providers", Map.of("bank", "X")))).isInstanceOf(CrmException.class);
    }

    @Test void onlyAnAdminCanChangeOrApply() {
        CrmContext.Ctx member = new CrmContext.Ctx(workspaceId, "someone", CrmRole.SALES_REP);
        assertThatThrownBy(() -> defaults.applyStarter(member)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> defaults.save(member, Map.of("reminderGapHours", 5))).isInstanceOf(CrmException.class);
    }
}
