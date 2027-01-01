package com.prowosma.backend.crm.app;

import org.springframework.stereotype.Component;

@Component
public class RecordOnlyWhatsApp implements MessageChannel {
    @Override public String id() { return "WHATSAPP"; }
    @Override public boolean live() { return false; }
    @Override public boolean send(String to, String toName, String subject, String content) { return true; }
}
