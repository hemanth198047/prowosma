package com.prowosma.backend.flow;

import com.prowosma.backend.ops.OpsContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * FLW-010: keeps linked business processes up to date without anyone pressing "tick what the modules prove".
 * Off with app.flows.sweep-enabled=false. Each pass looks at up to 200 processes, the longest-unchecked first, and skips workspaces where the module is switched off.
 * It only ticks steps another module proves; it never creates or changes records elsewhere.
 */
@Component
public class FlowSweeper {
    private static final Logger log = LoggerFactory.getLogger(FlowSweeper.class);
    private final FlowService flows; private final OpsContext ops;
    @Value("${app.flows.sweep-enabled:true}") private boolean enabled = true;
    public FlowSweeper(FlowService flows, OpsContext ops) { this.flows = flows; this.ops = ops; }

    @Scheduled(fixedDelayString = "${app.flows.sweep-ms:600000}", initialDelayString = "${app.flows.sweep-initial-ms:120000}")
    public void sweep() { if (enabled) run(); }

    /** One pass; returns the number of steps ticked. Public so it can be run and tested directly. */
    public int run() {
        int ticked = 0;
        try { for (String[] p : flows.dueForAutoSync(200)) { try { if (ops.isOn(p[0], OpsContext.FLOWS)) ticked += flows.autoSync(p[0], p[1]); } catch (RuntimeException one) { log.warn("flows sweep: one process failed: {}", one.getClass().getSimpleName()); } } }
        catch (RuntimeException e) { log.warn("flows sweep failed: {}", e.getClass().getSimpleName()); }
        if (ticked > 0) log.info("flows: ticked {} step(s) from other modules", ticked);
        return ticked;
    }
}
