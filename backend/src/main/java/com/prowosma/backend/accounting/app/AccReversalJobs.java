package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.AccRole;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/** Hourly: post the automatic reversals that have come due, for every workspace that has accounting switched on. */
@Component
@Slf4j
public class AccReversalJobs {
    private final AccScheduledReversals reversals;
    private final AccFeature feature;

    @Value("${app.accounting.jobs-enabled:true}")
    private boolean enabled = true;

    public AccReversalJobs(AccScheduledReversals reversals, AccFeature feature) { this.reversals = reversals; this.feature = feature; }

    @Scheduled(fixedDelayString = "${app.accounting.reversal-sweep-ms:3600000}", initialDelayString = "${app.accounting.reversal-initial-ms:120000}")
    public void sweep() {
        if (!enabled) return;
        LocalDate today = LocalDate.now();
        try {
            for (String org : reversals.organizationsWithDueItems(today)) {
                try {
                    feature.require(org);
                    AccScheduledReversals.RunResult r = reversals.runDue(new AccContext.Ctx(org, "system", AccRole.ACC_ADMIN), today);
                    if (r.done() + r.failed() > 0) log.info("accounting: {} automatic reversal(s) posted, {} failed", r.done(), r.failed());
                } catch (RuntimeException e) {
                    log.warn("accounting reversal sweep skipped a workspace: {}", e.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException e) {
            log.warn("accounting reversal sweep failed: {}", e.getClass().getSimpleName());
        }
    }
}
