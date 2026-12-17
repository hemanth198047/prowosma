package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CrmMarketingTest {
    CrmStore store; CrmMarketing marketing;
    final CrmContext.Ctx marketer = new CrmContext.Ctx("orgA", "m@a.com", CrmRole.MARKETING);
    final CrmContext.Ctx support = new CrmContext.Ctx("orgA", "s@a.com", CrmRole.SUPPORT_AGENT);

    @BeforeEach void setUp() { store = mock(CrmStore.class); marketing = new CrmMarketing(store, mock(CrmAudit.class)); }

    private CrmCampaign c(String name) { CrmCampaign c = new CrmCampaign(); c.setId("m1"); c.setName(name); c.setCurrency("INR"); c.setActualCost(new BigDecimal("40000")); return c; }
    private static CrmLead lead(String status, String cat, String dealId) { CrmLead l = new CrmLead(); l.setStatus(status); l.setScoreCategory(cat); l.setConvertedDealId(dealId); return l; }

    @Test void aCampaignNeedsANameAndSaneDates() {
        doReturn(c(" ")).when(store).create(eq(CrmCampaign.class), any(), any());
        assertThatThrownBy(() -> marketing.create(marketer, Map.of())).isInstanceOf(CrmException.class).hasMessageContaining("name");
        CrmCampaign bad = c("Webinar"); bad.setStartDate(LocalDate.of(2027, 2, 1)); bad.setEndDate(LocalDate.of(2027, 1, 1));
        doReturn(bad).when(store).create(eq(CrmCampaign.class), any(), any());
        assertThatThrownBy(() -> marketing.create(marketer, Map.of())).hasMessageContaining("end date");
    }
    @Test void anUnknownTypeOrNegativeBudgetIsRefused() {
        CrmCampaign t = c("X"); t.setType("TELEPATHY"); doReturn(t).when(store).create(eq(CrmCampaign.class), any(), any());
        assertThatThrownBy(() -> marketing.create(marketer, Map.of())).hasMessageContaining("campaign type");
        CrmCampaign n = c("X"); n.setBudget(new BigDecimal("-1")); doReturn(n).when(store).create(eq(CrmCampaign.class), any(), any());
        assertThatThrownBy(() -> marketing.create(marketer, Map.of())).hasMessageContaining("negative");
    }
    @Test void supportCannotCreateCampaigns() {
        assertThatThrownBy(() -> marketing.create(support, Map.of())).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
    }
    @Test void performanceCountsLeadsConversionsAndWonValueAndCostPerLead() {
        when(store.load(eq(CrmCampaign.class), any(), eq(CrmObject.CAMPAIGN), any(), eq("m1"), any())).thenReturn(c("Diwali"));
        List<CrmLead> leads = List.of(lead("CONVERTED", "HOT", "d1"), lead("NEW", "HOT", null), lead("QUALIFIED", "COLD", null), lead("NEW", "WARM", null));
        CrmDeal won = new CrmDeal(); won.setAmount(new BigDecimal("1500000")); won.setCurrency("INR");
        doReturn(new CrmStore.Page<>(leads, 4, 0, 100)).doReturn(new CrmStore.Page<>(List.of(won), 1, 0, 100)).when(store).page(any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean(), anyInt(), anyInt());
        Map<String, Object> p = marketing.performance(marketer, "m1");
        assertThat(p).containsEntry("leads", 4L).containsEntry("hotLeads", 2L).containsEntry("converted", 1L).containsEntry("dealsWon", 1L);
        assertThat(((Map<?, ?>) p.get("wonValueByCurrency")).get("INR")).isEqualTo(new BigDecimal("1500000"));
        assertThat((BigDecimal) p.get("costPerLead")).isEqualByComparingTo("10000.00");
    }
    @Test void aRoleThatCannotReadLeadsGetsAnHonestHiddenFlagInsteadOfZeros() {
        when(store.load(eq(CrmCampaign.class), any(), eq(CrmObject.CAMPAIGN), any(), eq("m1"), any())).thenReturn(c("Diwali"));
        Map<String, Object> p = marketing.performance(support, "m1");
        assertThat(p).containsEntry("leadsHidden", true).doesNotContainKey("leads");
    }
}
