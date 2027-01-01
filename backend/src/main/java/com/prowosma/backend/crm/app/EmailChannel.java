package com.prowosma.backend.crm.app;

import org.springframework.stereotype.Component;

@Component
public class EmailChannel implements MessageChannel {
    private final MailGateway mail;
    public EmailChannel(MailGateway mail) { this.mail = mail; }
    @Override public String id() { return "EMAIL"; }
    @Override public boolean live() { return true; }
    @Override public boolean send(String to, String toName, String subject, String content) { return mail.send(to, toName, subject, content); }
}
