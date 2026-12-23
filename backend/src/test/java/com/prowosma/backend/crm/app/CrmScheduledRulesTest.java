package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.core.RuleEngine;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Rules that fire from a nightly job on records that have gone quiet. Uses the in-memory database. */
class CrmScheduledRulesTest extends ProwosmaTestBase {
    @Autowired CrmAutomation automation;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx sys;

    @BeforeEach void clean() {
        for (String c : new String[]{"crm_leads", "crm_deals", "crm_automation_rules", "crm_automation_runs"}) mongoTemplate.dropCollection(c);
        sys = new CrmContext.Ctx(workspaceId, "system", CrmRole.CRM_ADMIN);
    }

    private CrmLead lead(String id, String status, int daysQuiet) {
        CrmLead l = new CrmLead(); l.setId(id); l.setOrganizationId(workspaceId); l.setStatus(status); l.setDisplayName(id);
        l.setCreatedAt(Instant.now().minus(200, ChronoUnit.DAYS)); l.setUpdatedAt(Instant.now().minus(daysQuiet, ChronoUnit.DAYS));
        l.setLastActivityAt(Instant.now().minus(daysQuiet, ChronoUnit.DAYS));
        return mongoTemplate.save(l);
    }
    private CrmAutomationRule rule(String event, String op, String value) {
        CrmAutomationRule r = new CrmAutomationRule(); r.setOrganizationId(workspaceId); r.setName("Nudge"); r.setEvent(event); r.setEnabled(true);
        CrmAutomationRule.Cond c = new CrmAutomationRule.Cond(); c.setField("daysInactive"); c.setOp(op); c.setValue(value); r.getConditions().add(c);
        CrmAutomationRule.Act a = new CrmAutomationRule.Act(); a.setType("ADD_TAG"); a.setParams(Map.of("tag", "gone-quiet")); r.getActions().add(a);
        return mongoTemplate.save(r);
    }

    @Test void onlyOpenRecordsQuietLongEnoughAreTouched_andOnlyOncePerMonth() {
        rule("LEAD_INACTIVE", "GT", "14");
        lead("quiet", "WORKING", 30); lead("busy", "WORKING", 2); lead("done", "CONVERTED", 90); lead("lost", "DISQUALIFIED", 90);
        assertThat(automation.runScheduledFor(sys, Instant.now())).isEqualTo(1);
        assertThat(mongoTemplate.findById("quiet", CrmLead.class).getTags()).contains("gone-quiet");
        assertThat(mongoTemplate.findById("busy", CrmLead.class).getTags()).doesNotContain("gone-quiet");
        assertThat(mongoTemplate.findById("done", CrmLead.class).getTags()).doesNotContain("gone-quiet");
        assertThat(mongoTemplate.findById("lost", CrmLead.class).getTags()).doesNotContain("gone-quiet");
        // the next night it does not repeat; 31 days later it may
        assertThat(automation.runScheduledFor(sys, Instant.now().plus(1, ChronoUnit.DAYS))).isZero();
        assertThat(automation.runScheduledFor(sys, Instant.now().plus(31, ChronoUnit.DAYS))).isEqualTo(2);   // "quiet" again, and "busy" which has now been quiet 33 days
    }

    @Test void disabledRulesAndOtherWorkspacesAreLeftAlone() {
        CrmAutomationRule r = rule("LEAD_INACTIVE", "GT", "14"); r.setEnabled(false); mongoTemplate.save(r);
        lead("quiet", "WORKING", 30);
        assertThat(automation.runScheduledFor(sys, Instant.now())).isZero();
        assertThat(automation.runScheduledFor(new CrmContext.Ctx("some-other-workspace", "system", CrmRole.CRM_ADMIN), Instant.now())).isZero();
    }

    @Test void theNewEventsAreValidRuleEvents() {
        assertThat(RuleEngine.EVENTS).contains("LEAD_INACTIVE", "DEAL_INACTIVE");
        assertThat(RuleEngine.validate("x", "LEAD_INACTIVE", List.of(new RuleEngine.Condition("daysInactive", "GT", "10")),
                List.of(new RuleEngine.Action("ADD_TAG", Map.of("tag", "t"))))).isEmpty();
    }

    private CrmAutomationRule mailRule(String to) {
        CrmAutomationRule r = rule("LEAD_INACTIVE", "GT", "14"); r.getActions().clear();
        CrmAutomationRule.Act a = new CrmAutomationRule.Act(); a.setType("SEND_EMAIL"); a.setParams(Map.of("to", to, "subject", "Lead gone quiet", "body", "Please follow up <now>")); r.getActions().add(a);
        return mongoTemplate.save(r);
    }

    @Test void anEmailActionReachesTheRecordOwnerOrAMember_andNeverAnOutsider() {
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        mailRule("OWNER");
        CrmLead l = lead("quiet", "WORKING", 30); l.setOwnerEmail("member@test.com"); mongoTemplate.save(l);
        assertThat(automation.runScheduledFor(sys, Instant.now())).isEqualTo(1);
        org.mockito.Mockito.verify(email).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.eq(workspaceId), org.mockito.ArgumentMatchers.eq("member@test.com"), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("Lead gone quiet"), org.mockito.ArgumentMatchers.argThat(h -> h.contains("&lt;now&gt;")));
        // an address outside the workspace is refused when the rule runs: nothing is sent and the run says why
        mongoTemplate.dropCollection("crm_automation_rules"); mongoTemplate.dropCollection("crm_automation_runs");
        mailRule("stranger@elsewhere.com");
        org.mockito.Mockito.clearInvocations(email);
        automation.runScheduledFor(sys, Instant.now());
        org.mockito.Mockito.verifyNoInteractions(email);
        assertThat(mongoTemplate.findAll(CrmAutomationRun.class).get(0).getStatus()).isEqualTo("FAILED");
    }

    @Test void anEmailActionNeedsARecipientAndSubject() {
        assertThat(RuleEngine.validate("x", "LEAD_INACTIVE", List.of(), List.of(new RuleEngine.Action("SEND_EMAIL", Map.of("to", "nobody", "subject", "s"))))).isNotEmpty();
        assertThat(RuleEngine.validate("x", "LEAD_INACTIVE", List.of(), List.of(new RuleEngine.Action("SEND_EMAIL", Map.of("to", "OWNER", "subject", " "))))).isNotEmpty();
        assertThat(RuleEngine.validate("x", "LEAD_INACTIVE", List.of(), List.of(new RuleEngine.Action("SEND_EMAIL", Map.of("to", "OWNER", "subject", "hi"))))).isEmpty();
    }
}
