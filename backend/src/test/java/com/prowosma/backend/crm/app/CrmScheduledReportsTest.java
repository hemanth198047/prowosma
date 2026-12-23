package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.model.CrmSavedReport;
import com.prowosma.backend.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/** Scheduled delivery of saved reports: the owner only, only when due, only once per period. E-mail is mocked: nothing real is sent. */
class CrmScheduledReportsTest extends ProwosmaTestBase {
    @Autowired CrmSavedReports reports;
    @MockitoBean EmailService email;

    @BeforeEach void clean() {
        mongoTemplate.dropCollection(CrmSavedReport.class);
        reset(email);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    private CrmSavedReport report(String schedule, Instant lastSent) {
        CrmSavedReport r = new CrmSavedReport(); r.setOrganizationId(workspaceId); r.setOwnerEmail("owner@test.com"); r.setName("Open <tickets> & more");
        r.setSection("tickets"); r.setFilters(new LinkedHashMap<>()); r.setSchedule(schedule); r.setLastSentAt(lastSent); r.setCreatedAt(Instant.now());
        return mongoTemplate.save(r);
    }

    @Test void aDueReportGoesToItsOwnerOnly_withTheNameEscaped_andIsNotSentAgainTheSameDay() {
        report("DAILY", null);
        assertThat(reports.deliverDue(Instant.now())).isEqualTo(1);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq("owner@test.com"), isNull(), eq("Report: Open <tickets> & more"), argThat(h -> h.contains("Open &lt;tickets&gt; &amp; more") && !h.contains("<tickets>")));
        verifyNoMoreInteractions(email);
        assertThat(reports.deliverDue(Instant.now().plus(2, ChronoUnit.HOURS))).isZero();
    }

    @Test void notScheduledOrNotYetDueMeansNothingIsSent() {
        report(null, null);
        report("WEEKLY", Instant.now().minus(3, ChronoUnit.DAYS));
        assertThat(reports.deliverDue(Instant.now())).isZero();
        verifyNoInteractions(email);
    }

    @Test void theDueRulesPerPeriod() {
        Instant now = Instant.now();
        CrmSavedReport w = new CrmSavedReport(); w.setSchedule("WEEKLY"); w.setLastSentAt(now.minus(7, ChronoUnit.DAYS));
        CrmSavedReport m = new CrmSavedReport(); m.setSchedule("MONTHLY"); m.setLastSentAt(now.minus(20, ChronoUnit.DAYS));
        assertThat(CrmSavedReports.due(w, now)).isTrue();
        assertThat(CrmSavedReports.due(m, now)).isFalse();
    }

    @Test void aFailedSendIsRetriedNextTime() {
        report("DAILY", null);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(false);
        assertThat(reports.deliverDue(Instant.now())).isZero();
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
        assertThat(reports.deliverDue(Instant.now())).isEqualTo(1);
    }
}
