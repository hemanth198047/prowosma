package com.prowosma.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Lets goal, sprint and project code hand an event to the automation rules without depending on the rules engine. A failing rule never breaks the save that caused it. */
@Slf4j
@Component
public class AutomationEvents {
    private final ObjectProvider<AutomationService> automations;
    public AutomationEvents(ObjectProvider<AutomationService> automations) { this.automations = automations; }

    public void fire(String trigger, String entityType, String entityId, Map<String, Object> ctx) {
        try {
            AutomationService svc = automations.getIfAvailable();
            if (svc != null) svc.trigger(trigger, entityType, entityId, ctx);
        } catch (RuntimeException e) {
            log.warn("automation rules failed after {} on {}: {}", trigger, entityId, e.getMessage());
        }
    }
}
