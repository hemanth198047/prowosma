package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Success plans and playbooks, against the in-memory database. */
class CrmSuccessPlansTest extends ProwosmaTestBase {
    @Autowired CrmSuccessPlans plans;
    CrmContext.Ctx admin, reader, outsider;
    String companyId;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_companies", "crm_success_plans", "crm_audit"}) mongoTemplate.dropCollection(c);
        admin = new CrmContext.Ctx(workspaceId, "boss@a.com", CrmRole.CRM_ADMIN);
        reader = new CrmContext.Ctx(workspaceId, "ro@a.com", CrmRole.READ_ONLY);
        outsider = new CrmContext.Ctx("another-workspace", "boss@b.com", CrmRole.CRM_ADMIN);
        CrmCompany c = new CrmCompany(); c.setOrganizationId(workspaceId); c.setName("Acme"); c.setOwnerEmail("boss@a.com"); c.setType("CUSTOMER");
        companyId = mongoTemplate.save(c).getId();
    }

    @Test void aPlaybookStartsAPlanWithDatedSteps() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", "onboarding"));
        assertThat(p.getTitle()).isEqualTo("Onboarding plan");
        assertThat(p.getSteps()).hasSize(4);
        assertThat(p.getSteps().get(0).getDueDate()).isEqualTo(LocalDate.now().plusDays(3));
        assertThat(p.getSteps()).allSatisfy(s -> assertThat(s.getId()).isNotBlank());
    }

    @Test void tickingAStepRecordsWho_andUntickingClearsIt() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", "RENEWAL"));
        String step = p.getSteps().get(0).getId();
        assertThat(plans.setStepDone(admin, p.getId(), step, true).getSteps().get(0).getDoneBy()).isEqualTo("boss@a.com");
        assertThat(plans.setStepDone(admin, p.getId(), step, false).getSteps().get(0).getDoneBy()).isNull();
        assertThatThrownBy(() -> plans.setStepDone(admin, p.getId(), "nope", true)).isInstanceOf(CrmException.class);
    }

    @Test void readersCanReadButNotChange_andOtherWorkspacesSeeNothing() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("title", "Grow account"));
        assertThat(plans.forCompany(reader, companyId)).hasSize(1);
        assertThatThrownBy(() -> plans.create(reader, companyId, Map.of("title", "x"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.update(reader, p.getId(), Map.of("status", "DONE"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.forCompany(outsider, companyId)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.update(outsider, p.getId(), Map.of("status", "DONE"))).isInstanceOf(CrmException.class);
    }

    @Test void badInputIsRefused() {
        assertThatThrownBy(() -> plans.create(admin, companyId, Map.of("playbook", "SECRET"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.create(admin, companyId, Map.of("title", " "))).isInstanceOf(CrmException.class);
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("title", "ok"));
        assertThatThrownBy(() -> plans.update(admin, p.getId(), Map.of("status", "PAUSED"))).isInstanceOf(CrmException.class);
    }
}
