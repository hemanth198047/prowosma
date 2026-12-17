package com.prowosma.backend.crm.app;

import com.prowosma.backend.service.EmailService;
import org.springframework.stereotype.Component;

/** Sends through whatever mail the workspace or server is set up with (workspace SMTP, server SMTP or Resend). Kept apart so the rest of the CRM compiles and tests without the mail libraries. */
@Component
public class MailGatewayImpl implements MailGateway {
    private final EmailService email;
    public MailGatewayImpl(EmailService email) { this.email = email; }
    @Override public boolean send(String to, String toName, String subject, String html) { return email.sendHtmlEmail(to, toName, subject, html); }
}
