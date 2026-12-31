package com.prowosma.backend.crm.support;

import jakarta.mail.*;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.search.FlagTerm;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * IMAP over TLS (port 993) or STARTTLS (port 143, required). Works with any ordinary mailbox, including free ones, using an app password. Only unseen mail in
 * one folder is read; a message is marked seen only after the intake has handled it. Certificates are checked against the host name; timeouts are short.
 */
@Component
public class ImapMailboxProvider implements MailboxProvider {
    static final int MAX_MESSAGE_BYTES = 10 * 1024 * 1024, MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024;
    @Override public String id() { return "IMAP"; }

    private Session session(Conn c) {
        Properties p = new Properties();
        String proto = "SSL".equals(c.security()) ? "imaps" : "imap";
        p.put("mail.store.protocol", proto);
        p.put("mail." + proto + ".host", c.host()); p.put("mail." + proto + ".port", String.valueOf(c.port()));
        p.put("mail." + proto + ".connectiontimeout", "8000"); p.put("mail." + proto + ".timeout", "15000"); p.put("mail." + proto + ".writetimeout", "10000");
        p.put("mail." + proto + ".ssl.checkserveridentity", "true");
        p.put("mail." + proto + ".ssl.protocols", "TLSv1.2 TLSv1.3");
        p.put("mail." + proto + ".peek", "true");
        if ("SSL".equals(c.security())) p.put("mail.imaps.ssl.enable", "true");
        else { p.put("mail.imap.starttls.enable", "true"); p.put("mail.imap.starttls.required", "true"); }
        return Session.getInstance(p);
    }

    private Store connect(Conn c) throws IOException {
        try {
            Store st = session(c).getStore("SSL".equals(c.security()) ? "imaps" : "imap");
            st.connect(c.host(), c.port(), c.username(), c.password());
            return st;
        } catch (AuthenticationFailedException e) { throw new IOException("The mailbox refused the user name or password.");
        } catch (MessagingException e) { throw new IOException("Could not connect to the mailbox (" + e.getClass().getSimpleName() + ")."); }
    }

    @Override public int test(Conn c) throws IOException {
        try (Store st = connect(c)) {
            Folder f = st.getFolder(c.folder()); if (!f.exists()) throw new IOException("The folder '" + c.folder() + "' does not exist.");
            f.open(Folder.READ_ONLY); try { return f.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false)).length; } finally { f.close(false); }
        } catch (MessagingException e) { throw new IOException("Could not read the mailbox (" + e.getClass().getSimpleName() + ")."); }
    }

    @Override public Batch fetch(Conn c, int max) throws IOException {
        Store st = connect(c);
        try {
            Folder f = st.getFolder(c.folder()); if (!f.exists()) throw new IOException("The folder '" + c.folder() + "' does not exist.");
            f.open(Folder.READ_WRITE);
            Message[] unseen = f.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
            List<Item> items = new ArrayList<>();
            for (int i = 0; i < unseen.length && items.size() < max; i++) {
                Message m = unseen[i]; Map<String, Object> mail = null; String problem = null;
                try {
                    if (m.getSize() > MAX_MESSAGE_BYTES) problem = "Message over 10 MB, skipped.";
                    else mail = toMap((MimeMessage) m);
                } catch (Exception e) { problem = "Message could not be read (" + e.getClass().getSimpleName() + ")."; }
                final Message msg = m; final Map<String, Object> mm = mail; final String pr = problem;
                items.add(new Item() {
                    public Map<String, Object> mail() { return mm; }
                    public void done() throws IOException { try { msg.setFlag(Flags.Flag.SEEN, true); } catch (MessagingException e) { throw new IOException("Could not mark a message as read."); } }
                    public String problem() { return pr; }
                });
            }
            final int left = unseen.length; final Folder fo = f;
            return new Batch() {
                public List<Item> items() { return items; }
                public int waiting() { return left; }
                public void close() throws IOException { try { if (fo.isOpen()) fo.close(false); st.close(); } catch (MessagingException e) { /* nothing to do */ } }
            };
        } catch (MessagingException e) { try { st.close(); } catch (MessagingException ignored) { } throw new IOException("Could not read the mailbox (" + e.getClass().getSimpleName() + ")."); }
        catch (IOException e) { try { st.close(); } catch (MessagingException ignored) { } throw e; }
    }

    // ───────────── message to the intake's format ─────────────
    static Map<String, Object> toMap(MimeMessage m) throws MessagingException, IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("messageId", header(m, "Message-ID"));
        Address[] from = m.getFrom();
        if (from != null && from.length > 0 && from[0] instanceof InternetAddress ia) { out.put("from", ia.getAddress() == null ? "" : ia.getAddress()); out.put("fromName", ia.getPersonal() == null ? "" : ia.getPersonal()); }
        List<String> to = new ArrayList<>();
        for (Message.RecipientType t : new Message.RecipientType[]{Message.RecipientType.TO, Message.RecipientType.CC}) { Address[] a = m.getRecipients(t); if (a != null) for (Address x : a) if (x instanceof InternetAddress y && y.getAddress() != null) to.add(y.getAddress()); }
        out.put("to", to);
        out.put("subject", m.getSubject() == null ? "" : m.getSubject());
        out.put("inReplyTo", ids(header(m, "In-Reply-To")));
        out.put("references", ids(header(m, "References")));
        out.put("autoSubmitted", header(m, "Auto-Submitted")); out.put("precedence", header(m, "Precedence"));
        StringBuilder text = new StringBuilder(), html = new StringBuilder(); List<Map<String, Object>> files = new ArrayList<>();
        walk(m, text, html, files);
        out.put("text", text.toString()); out.put("html", html.toString()); out.put("attachments", files);
        return out;
    }

    private static String header(MimeMessage m, String name) throws MessagingException { String[] v = m.getHeader(name); return v == null || v.length == 0 || v[0] == null ? "" : v[0].trim(); }
    static List<String> ids(String v) { List<String> out = new ArrayList<>(); if (v == null) return out; java.util.regex.Matcher x = java.util.regex.Pattern.compile("<[^<>\\s]{1,300}>").matcher(v); while (x.find()) out.add(x.group()); return out; }

    private static void walk(Part p, StringBuilder text, StringBuilder html, List<Map<String, Object>> files) throws MessagingException, IOException {
        if (p.isMimeType("multipart/*")) { Multipart mp = (Multipart) p.getContent(); for (int i = 0; i < mp.getCount(); i++) walk(mp.getBodyPart(i), text, html, files); return; }
        String disp = p.getDisposition(), name = p.getFileName();
        boolean attachment = Part.ATTACHMENT.equalsIgnoreCase(disp) || name != null;
        if (!attachment && p.isMimeType("text/plain")) { if (text.length() < 20000) text.append(String.valueOf(p.getContent())); return; }
        if (!attachment && p.isMimeType("text/html")) { if (html.length() < 40000) html.append(String.valueOf(p.getContent())); return; }
        if (p.isMimeType("message/rfc822")) return;
        if (!attachment && disp == null) return;
        String fn = name == null ? "attachment" : MimeUtility.decodeText(name);
        if (p.getSize() > MAX_ATTACHMENT_BYTES) { Map<String, Object> f = new LinkedHashMap<>(); f.put("name", fn); f.put("base64", Base64.getEncoder().encodeToString(new byte[MAX_ATTACHMENT_BYTES + 1])); f.put("contentType", "application/octet-stream"); files.add(f); return; }
        try (InputStream in = p.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) { b.write(buf, 0, n); if (b.size() > MAX_ATTACHMENT_BYTES + 1) break; }
            Map<String, Object> f = new LinkedHashMap<>(); f.put("name", fn); f.put("base64", Base64.getEncoder().encodeToString(b.toByteArray())); String ct = p.getContentType(); f.put("contentType", ct == null ? "application/octet-stream" : ct.split(";")[0].trim()); files.add(f);
        }
    }
}
