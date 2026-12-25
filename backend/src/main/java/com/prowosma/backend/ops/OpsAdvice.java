package com.prowosma.backend.ops;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/** One error shape for the inventory and procurement controllers. */
/** Ordered ahead of the global handler: without this, the catch-all handler answers first and every refusal (feature off, forbidden, conflict) becomes a 500. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = {"com.prowosma.backend.inventory", "com.prowosma.backend.procurement", "com.prowosma.backend.files", "com.prowosma.backend.chat", "com.prowosma.backend.schedule", "com.prowosma.backend.timeplan", "com.prowosma.backend.bi", "com.prowosma.backend.aigov", "com.prowosma.backend.expense", "com.prowosma.backend.assets", "com.prowosma.backend.forms", "com.prowosma.backend.board", "com.prowosma.backend.subs", "com.prowosma.backend.lowcode", "com.prowosma.backend.secgov", "com.prowosma.backend.command", "com.prowosma.backend.flow", "com.prowosma.backend.platform", "com.prowosma.backend.hub", "com.prowosma.backend.prefs", "com.prowosma.backend.commerce", "com.prowosma.backend.mfg", "com.prowosma.backend.field", "com.prowosma.backend.planning", "com.prowosma.backend.devqa"})
public class OpsAdvice {
    @ExceptionHandler(OpsException.class)
    public ResponseEntity<Map<String, Object>> handle(OpsException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
