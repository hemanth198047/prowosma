package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Support tiers: per-company response and resolution targets for tickets, against the in-memory database. */
class CrmSlaTiersTest extends ProwosmaTestBase {
    @Autowired CrmServiceDesk desk;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx admin, agent, outsider;
    String gold, plain;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_companies", "crm_tickets", "crm_sla_tiers", "crm_sla_hours", "crm_audit", "crm_desk_config", "crm_counters"}) mongoTemplate.dropCollection(c);
        admin = new CrmContext.Ctx(workspaceId, "boss@a.com", CrmRole.CRM_ADMIN);
        agent = new CrmContext.Ctx(workspaceId, "ro@a.com", CrmRole.SUPPORT_AGENT);
        outsider = new CrmContext.Ctx("another-workspace", "boss@b.com", CrmRole.CRM_ADMIN);
        gold = company("Gold Co"); plain = company("Plain Co");
    }
    String company(String name) {
        CrmCompany c = new CrmCompany(); c.setOrganizationId(workspaceId); c.setName(name); c.setOwnerEmail("boss@a.com"); c.setType("CUSTOMER");
        return mongoTemplate.save(c).getId();
    }
    Map<String, Object> goldTier() { return Map.of("name", "Gold", "targets", Map.of("HIGH", Map.of("responseHours", 1, "resolutionHours", 8))); }
    /** Whole hours, rounded: the ticket is stamped a few milliseconds after its due time is worked out. */
    long hours(java.time.Instant from, java.time.Instant to) { return Math.round(Duration.between(from, to).toMinutes() / 60.0); }

    @Test void aCompanyOnATierGetsItsTargets_otherCompaniesAndOtherPrioritiesKeepTheStandardOnes() {
        desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of(gold, "gold")));
        CrmTicket a = desk.create(admin, Map.of("subject", "Down", "priority", "HIGH", "companyId", gold));
        assertThat(hours(a.getCreatedAt(), a.getResponseDueAt())).isEqualTo(1);
        assertThat(hours(a.getCreatedAt(), a.getResolutionDueAt())).isEqualTo(8);
        CrmTicket b = desk.create(admin, Map.of("subject", "Down", "priority", "HIGH", "companyId", plain));
        assertThat(hours(b.getCreatedAt(), b.getResponseDueAt())).as("standard HIGH is 4 hours").isEqualTo(4);
        CrmTicket c = desk.create(admin, Map.of("subject", "Slow", "priority", "LOW", "companyId", gold));
        assertThat(hours(c.getCreatedAt(), c.getResponseDueAt())).as("the tier says nothing about LOW").isEqualTo(24);
        CrmTicket d = desk.create(admin, Map.of("subject", "No company", "priority", "HIGH"));
        assertThat(hours(d.getCreatedAt(), d.getResponseDueAt())).isEqualTo(4);
    }

    @Test void changingAPriorityRecalculatesFromTheTier() {
        desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of(gold, "Gold")));
        CrmTicket t = desk.create(admin, Map.of("subject", "x", "priority", "MEDIUM", "companyId", gold));
        assertThat(hours(t.getCreatedAt(), t.getResponseDueAt())).isEqualTo(8);
        CrmTicket up = desk.update(admin, t.getId(), Map.of("priority", "HIGH", "version", t.getVersion()));
        assertThat(hours(up.getCreatedAt(), up.getResponseDueAt())).isEqualTo(1);
    }

    @Test void badTiersAreRefused_onlyAdminsChangeThem_andNothingCrossesWorkspaces() {
        assertThatThrownBy(() -> desk.saveTiers(agent, Map.of("tiers", List.of()))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(Map.of("name", " "))))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(goldTier(), Map.of("name", "GOLD"))))).as("duplicate name").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(Map.of("name", "X", "targets", Map.of("HIGH", Map.of("responseHours", 9, "resolutionHours", 3))))))).as("response longer than resolution").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(Map.of("name", "X", "targets", Map.of("SOON", Map.of("responseHours", 1, "resolutionHours", 3))))))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(Map.of("name", "X", "targets", Map.of("HIGH", Map.of("responseHours", "soon", "resolutionHours", 3))))))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of(gold, "Silver")))).as("unknown tier").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of("ghost", "Gold")))).as("unknown company").isInstanceOf(CrmException.class);
        String other = mongoTemplate.save(otherCompany()).getId();
        assertThatThrownBy(() -> desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of(other, "Gold")))).as("another workspace's company").isInstanceOf(CrmException.class);
        desk.saveTiers(admin, Map.of("tiers", List.of(goldTier()), "assignments", Map.of(gold, "Gold")));
        assertThat(desk.tiers(agent).getTiers()).hasSize(1);
        assertThat(desk.tiers(outsider).getTiers()).isEmpty();
    }
    CrmCompany otherCompany() { CrmCompany c = new CrmCompany(); c.setOrganizationId("another-workspace"); c.setName("Elsewhere"); c.setOwnerEmail("boss@b.com"); return c; }
}
