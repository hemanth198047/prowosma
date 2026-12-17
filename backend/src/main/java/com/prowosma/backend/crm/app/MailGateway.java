package com.prowosma.backend.crm.app;

/** The one place the CRM hands a message to the app's e-mail service. A fake in tests; {@link MailGatewayImpl} in the running app. */
public interface MailGateway {
    /** True only if the message was handed to a mail server. */
    boolean send(String to, String toName, String subject, String html);
}
