package com.prowosma.backend.crm.app;

import org.springframework.stereotype.Component;

/** SMS and WhatsApp until a provider is connected. Nothing leaves the server: the send is logged as "recorded". Replace with a real adapter when a provider account exists. */
@Component
public class RecordOnlyChannel implements MessageChannel {
    @Override public String id() { return "SMS"; }
    @Override public boolean live() { return false; }
    @Override public boolean send(String to, String toName, String subject, String content) { return true; }
}
