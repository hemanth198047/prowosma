package com.prowosma.backend.crm.app;

import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** PERF-010: the marketing list export used to stop silently at 5,000 people. In-memory database; nothing is mailed. */
class CrmMarketingExportTest extends TwoWorkspaceTestBase {
    @Autowired CrmMarketingPlus marketing;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;

    @Test void everyoneWhoMayBeMailedIsExportedEvenPastFiveThousandAndOnlyFromThisWorkspace() {
        for (String c : new String[]{"crm_leads", "crm_mkt_lists"}) mongoTemplate.dropCollection(c);
        List<CrmLead> leads = new ArrayList<>();
        for (int i = 0; i < 5230; i++) {
            CrmLead l = new CrmLead(); l.setId("l" + i); l.setOrganizationId(workspaceId); l.setStatus("WORKING"); l.setDisplayName("Person " + i); l.setEmail("p" + i + "@x.test");
            l.setMarketingConsent(i % 10 != 0); l.setOwnerEmail(ownerEmail); l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now()); leads.add(l);
        }
        CrmLead foreign = new CrmLead(); foreign.setId("f1"); foreign.setOrganizationId(otherWorkspaceId); foreign.setStatus("WORKING"); foreign.setDisplayName("Foreign"); foreign.setEmail("foreign@x.test"); foreign.setMarketingConsent(true); foreign.setOwnerEmail("x@x.test");
        leads.add(foreign);
        mongoTemplate.insertAll(leads);
        CrmMktList list = new CrmMktList(); list.setId("all"); list.setOrganizationId(workspaceId); list.setName("All"); list.setKind("LEAD"); list.setMode("DYNAMIC"); list.setCriteria(Map.of());
        mongoTemplate.save(list);
        CrmContext.Ctx sys = new CrmContext.Ctx(workspaceId, "system", CrmRole.CRM_ADMIN);
        String csv = marketing.exportCsv(sys, "all");
        long consenting = 5230 - 523;
        assertThat(csv.lines().filter(l -> l.contains("@x.test")).count()).isEqualTo(consenting);
        assertThat(csv.lines().filter(l -> l.contains("@x.test")).distinct().count()).isEqualTo(consenting);
        assertThat(csv).doesNotContain("foreign@x.test");
    }
}
