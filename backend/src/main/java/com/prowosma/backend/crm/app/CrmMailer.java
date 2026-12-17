package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDate;
import java.util.*;

/**
 * Sends a quote, or a ticket reply, to the customer by e-mail through the app's own mail setup. Nothing changes state unless the mail
 * was actually handed to a mail server: a quote stays "approved" and a reply is not logged if sending fails. Everything the person typed is
 * HTML-escaped. Needs working mail settings (server or workspace SMTP, or Resend); without them sending fails with a clear message.
 */
@Service
public class CrmMailer {
    private final CrmStore store;
    private final CrmAudit audit;
    private final MailGateway mail;
    private final CrmCommercial commercial;
    private final CrmServiceDesk desk;

    public CrmMailer(CrmStore store, CrmAudit audit, MailGateway mail, CrmCommercial commercial, CrmServiceDesk desk) { this.store = store; this.audit = audit; this.mail = mail; this.commercial = commercial; this.desk = desk; }

    private static String h(Object o) { return o == null ? "" : HtmlUtils.htmlEscape(String.valueOf(o)); }

    private String recipient(CrmContext.Ctx ctx, String contactId, String what) {
        if (contactId == null || contactId.isBlank()) throw CrmException.invalid("Pick a contact on the " + what + " first. That is who the e-mail goes to.");
        CrmContact c = store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, contactId, "contact");
        if (c.getEmails() == null || c.getEmails().isEmpty()) throw CrmException.invalid(c.getDisplayName() + " has no e-mail address. Add one to the contact first.");
        if (c.isUnsubscribed()) throw CrmException.conflict("UNSUBSCRIBED", c.getDisplayName() + " has asked not to be e-mailed.");
        return c.getEmails().get(0);
    }

    static String quoteHtml(CrmQuote q, String message) {
        StringBuilder b = new StringBuilder("<div style=\"font-family:sans-serif;max-width:640px\"><h2>Quote ").append(h(q.getNumber())).append(q.getTitle() == null ? "" : " – " + h(q.getTitle())).append("</h2>");
        if (message != null && !message.isBlank()) b.append("<p>").append(h(message.trim()).replace("\n", "<br>")).append("</p>");
        b.append("<table style=\"border-collapse:collapse;width:100%\"><tr><th align=\"left\">Item</th><th align=\"right\">Qty</th><th align=\"right\">Price</th><th align=\"right\">Amount</th></tr>");
        for (CrmQuote.Line l : q.getLines()) b.append("<tr><td>").append(h(l.getDescription())).append("</td><td align=\"right\">").append(h(l.getQuantity() == null ? "" : l.getQuantity().stripTrailingZeros().toPlainString())).append("</td><td align=\"right\">").append(h(l.getUnitPrice())).append("</td><td align=\"right\">").append(h(l.getNetAmount())).append("</td></tr>");
        b.append("</table><p>Tax: ").append(h(q.getCurrency())).append(' ').append(h(q.getTaxTotal())).append("<br><strong>Total: ").append(h(q.getCurrency())).append(' ').append(h(q.getTotal())).append("</strong></p>");
        if (q.getValidUntil() != null) b.append("<p>Valid until ").append(h(q.getValidUntil())).append(".</p>");
        if (q.getTerms() != null && !q.getTerms().isBlank()) b.append("<p><em>").append(h(q.getTerms()).replace("\n", "<br>")).append("</em></p>");
        return b.append("</div>").toString();
    }

    /** E-mails an approved quote to its contact and marks it sent. */
    public CrmQuote sendQuote(CrmContext.Ctx ctx, String quoteId, String message) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, quoteId, "quote");
        if (!"APPROVED".equals(q.getStatus())) throw CrmException.conflict("NOT_APPROVED", q.isNeedsApproval() ? "This quote has a discount above " + QuoteMath.APPROVAL_DISCOUNT_PCT + "% and needs approval before it is sent." : "Submit the quote first.");
        if (q.getValidUntil() != null && q.getValidUntil().isBefore(LocalDate.now())) throw CrmException.conflict("EXPIRED", "The valid-until date has passed. Change it before sending.");
        String to = recipient(ctx, q.getContactId(), "quote");
        boolean ok;
        try { ok = mail.send(to, null, "Quote " + q.getNumber() + (q.getTitle() == null ? "" : " – " + q.getTitle()), quoteHtml(q, message)); }
        catch (RuntimeException e) { ok = false; }
        if (!ok) throw new CrmException(org.springframework.http.HttpStatus.BAD_GATEWAY, "MAIL_NOT_SENT", "The e-mail couldn't be sent, so the quote was not marked as sent. Check the mail settings with your admin, or send it yourself and use \"Mark as sent\".");
        CrmQuote saved = commercial.markSent(ctx, quoteId);
        audit.record(ctx, "EMAIL", "QUOTE", quoteId, Map.of("to", Arrays.asList(null, to)), null);
        return saved;
    }

    /** E-mails a reply on a ticket and logs it as a public reply. */
    public CrmTicket replyByEmail(CrmContext.Ctx ctx, String ticketId, String body) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, ticketId, "ticket");
        if (body == null || body.isBlank()) throw CrmException.invalid("Write the reply first.");
        if (body.length() > 10000) throw CrmException.invalid("That reply is too long (10,000 characters at most).");
        if ("CLOSED".equals(t.getStatus())) throw CrmException.conflict("CLOSED", "This ticket is closed. Reopen it to reply.");
        String to = recipient(ctx, t.getContactId(), "ticket");
        String html = "<div style=\"font-family:sans-serif;max-width:640px\"><p>" + h(body.trim()).replace("\n", "<br>") + "</p><hr><p style=\"color:#666\">Ticket " + h(t.getNumber()) + ": " + h(t.getSubject()) + "</p></div>";
        boolean ok;
        try { ok = mail.send(to, null, "Re: [" + t.getNumber() + "] " + t.getSubject(), html); } catch (RuntimeException e) { ok = false; }
        if (!ok) throw new CrmException(org.springframework.http.HttpStatus.BAD_GATEWAY, "MAIL_NOT_SENT", "The e-mail couldn't be sent, so the reply was not logged. Check the mail settings with your admin.");
        CrmTicket saved = desk.comment(ctx, ticketId, body.trim(), false);
        audit.record(ctx, "EMAIL", "TICKET", ticketId, Map.of("to", Arrays.asList(null, to)), null);
        return saved;
    }
}
