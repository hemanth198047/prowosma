package com.prowosma.backend.crm.support;

import com.prowosma.backend.config.TenantGate;
import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import com.prowosma.backend.forms.FormScanner;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.prowosma.backend.crm.support.SupportAdmin.s;

/**
 * E-mail-to-ticket intake. A connector (or any approved mail relay) posts each message it reads from the support mailbox here, with the intake secret.
 * The intake never logs in to a mailbox itself and holds no mailbox credentials. It ignores automatic mail and its own replies, drops duplicates,
 * keeps replies on the right ticket, accepts a reply only from the person it belongs to, and scans every attachment.
 */
@Service
public class SupportInbound {
    private static final Pattern NUMBER = Pattern.compile("\\[(T-\\d{5})]");
    private static final Set<String> BLOCKED_EXT = Set.of("exe", "bat", "cmd", "com", "scr", "js", "jse", "vbs", "vbe", "wsf", "jar", "msi", "ps1", "sh", "dll", "iso", "lnk", "hta", "reg", "apk", "app");
    static final int MAX_FILES = 5; static final long MAX_BYTES = 5L * 1024 * 1024;
    private final CrmStore store; private final SupportAdmin admin; private final CrmServiceDesk desk; private final ObjectProvider<FormScanner> scanner;

    private final com.prowosma.backend.crm.app.CrmEmailing emailing;
    public SupportInbound(CrmStore store, SupportAdmin admin, CrmServiceDesk desk, ObjectProvider<FormScanner> scanner, com.prowosma.backend.crm.app.CrmEmailing emailing) { this.emailing = emailing; this.store = store; this.admin = admin; this.desk = desk; this.scanner = scanner; }

    private static boolean same(String a, String b) { return MessageDigest.isEqual(a.getBytes(java.nio.charset.StandardCharsets.UTF_8), b.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

    private static List<String> list(Object v) { List<String> out = new ArrayList<>(); if (v instanceof List<?> l) for (Object o : l) if (!s(o).isEmpty()) out.add(s(o)); return out; }

    @SuppressWarnings("unchecked")
    public Map<String, Object> receive(String key, String secret, Map<String, Object> b) {
        Config c = key == null || key.length() < 16 ? null : store.mongo().findOne(Query.query(Criteria.where("inboundKey").is(key).and("inboundEnabled").is(true)), Config.class);
        if (c == null || c.getInboundSecretHash() == null || secret == null || !same(SignatureRules.sha256(secret), c.getInboundSecretHash())) throw CrmException.notFound("mail intake");
        return intake(c, b);
    }

    /** The intake once the caller is known: the web hook checks its secret first; the built-in mailbox connector calls this for the workspace it polls. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> intake(Config c, Map<String, Object> b) {
        TenantGate.require(c.getId());
        String org = c.getId(), mailbox = s(c.getMailboxAddress()).toLowerCase(Locale.ROOT);
        String messageId = s(b.get("messageId")), from = s(b.get("from")).toLowerCase(Locale.ROOT);
        if (messageId.isEmpty() || messageId.length() > 300) throw CrmException.invalid("The message needs a message id of up to 300 characters.");
        if (!SupportAdmin.EMAIL.matcher(from).matches() || from.length() > 200) throw CrmException.invalid("The message needs a valid sender address.");
        // a delivery-failure notice for something we mailed is recorded against that address, not turned into a ticket
        Map<String, Object> bounce = emailing.handleIncomingBounce(org, b);
        if (bounce != null) return bounce;
        List<String> to = new ArrayList<>(); for (String x : list(b.get("to"))) to.add(x.toLowerCase(Locale.ROOT));
        if (!to.contains(mailbox)) throw CrmException.invalid("This message wasn't addressed to the support mailbox.").with("mailbox", mailbox);

        // never answer or open tickets for automatic mail, or for mail from our own addresses (which would loop)
        String auto = s(b.get("autoSubmitted")).toLowerCase(Locale.ROOT), prec = s(b.get("precedence")).toLowerCase(Locale.ROOT);
        if ((!auto.isEmpty() && !auto.equals("no")) || Set.of("bulk", "junk", "list", "auto_reply").contains(prec)) return Map.of("result", "IGNORED", "reason", "AUTOMATIC_MAIL");
        if (from.equals(mailbox) || c.getAllowedSendAs().contains(from)) return Map.of("result", "IGNORED", "reason", "OWN_ADDRESS");

        Inbound rec = new Inbound(); rec.setOrganizationId(org); rec.setMessageId(messageId); rec.setAt(Instant.now());
        Query same = Query.query(Criteria.where("organizationId").is(org).and("messageId").is(messageId));
        Inbound seen = store.mongo().findOne(same, Inbound.class);
        if (seen != null) return Map.of("result", "DUPLICATE", "ticketId", seen.getTicketId() == null ? "" : seen.getTicketId());
        try { store.mongo().insert(rec); }
        catch (DuplicateKeyException e) {   // two copies arriving together: the unique index lets only one through
            Inbound old = store.mongo().findOne(same, Inbound.class);
            return Map.of("result", "DUPLICATE", "ticketId", old == null || old.getTicketId() == null ? "" : old.getTicketId());
        }
        try {
            Map<String, Object> out = process(c, rec, b, from);
            return out;
        } catch (RuntimeException e) {
            store.mongo().remove(rec);   // so the connector's retry isn't mistaken for a duplicate
            throw e;
        }
    }

    private Map<String, Object> process(Config c, Inbound rec, Map<String, Object> b, String from) {
        String org = c.getId();
        CrmContext.Ctx sys = new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN);
        String subject = s(b.get("subject")), text = s(b.get("text"));
        if (text.isEmpty()) text = s(b.get("html")).replaceAll("(?is)<(script|style).*?</\\1>", " ").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        if (text.length() > 5000) text = text.substring(0, 5000);
        String name = s(b.get("fromName")); if (name.length() > 120) name = name.substring(0, 120);
        subject = subject.replaceFirst("(?i)^((re|fwd?|aw)\\s*:\\s*)+", "").trim();
        if (subject.isEmpty()) subject = "(no subject)";
        if (subject.length() > 200) subject = subject.substring(0, 200);

        CrmTicket target = threadTicket(org, list(b.get("inReplyTo")), list(b.get("references")), s(b.get("subject")));
        String note = null;
        if (target != null) {
            boolean theirs = from.equalsIgnoreCase(s(target.getCustomFields().get("requesterEmail"))) || contactHas(target.getContactId(), from);
            if (!theirs) { note = "Referenced " + target.getNumber() + " from a different sender."; target = null; }
            else if ("CLOSED".equals(target.getStatus()) || target.getMergedInto() != null) { note = "Follows up on closed ticket " + target.getNumber() + "."; target = null; }
        }
        CrmTicket t; String result;
        if (target != null) {
            CrmTicket.Comment cm = new CrmTicket.Comment();
            cm.setId(UUID.randomUUID().toString().substring(0, 8)); cm.setAuthor("customer:" + from); cm.setBody(text.isEmpty() ? "(empty message)" : text); cm.setAt(Instant.now());
            target.getComments().add(cm); store.save(target, sys, null);
            if (Set.of("WAITING_CUSTOMER", "RESOLVED").contains(target.getStatus())) desk.setStatus(sys, target.getId(), "OPEN", null);
            t = target; result = "REPLY_ADDED";
        } else {
            long lastHour = store.mongo().count(Query.query(Criteria.where("organizationId").is(org).and("channel").is("EMAIL").and("customFields.requesterEmail").is(from).and("createdAt").gte(Instant.now().minus(1, ChronoUnit.HOURS))), CrmTicket.class);
            if (lastHour >= 20) throw CrmException.conflict("TOO_MANY", "Too many tickets from this sender in the last hour.");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("subject", subject); body.put("description", (note == null ? "" : note + "\n\n") + (text.isEmpty() ? "(empty message)" : text)); body.put("channel", "EMAIL");
            CrmDeskConfig dc = store.mongo().findById(org, CrmDeskConfig.class);
            if (dc != null && dc.getWebDefaultAssignee() != null && !dc.getWebDefaultAssignee().isBlank()) body.put("ownerEmail", dc.getWebDefaultAssignee());
            CrmContact contact = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("emails").is(from).and("archived").is(false)), CrmContact.class);
            if (contact != null) { body.put("contactId", contact.getId()); if (contact.getPrimaryCompanyId() != null) body.put("companyId", contact.getPrimaryCompanyId()); }
            Map<String, Object> cf = new LinkedHashMap<>(); cf.put("requesterEmail", from); cf.put("requesterName", name); cf.put("inboundMessageId", rec.getMessageId());
            body.put("customFields", cf);
            t = desk.create(sys, body); result = "TICKET_CREATED";
        }
        List<String> notes = attachments(org, t, b.get("attachments"));
        if (!notes.isEmpty()) {
            CrmTicket fresh = store.mongo().findById(t.getId(), CrmTicket.class);
            CrmTicket.Comment cm = new CrmTicket.Comment();
            cm.setId(UUID.randomUUID().toString().substring(0, 8)); cm.setAuthor("system"); cm.setInternal(true); cm.setAt(Instant.now()); cm.setBody("Attachments: " + String.join("; ", notes));
            fresh.getComments().add(cm); store.save(fresh, sys, null);
        }
        rec.setTicketId(t.getId()); rec.setResult(result); store.mongo().save(rec);
        return Map.of("result", result, "ticketId", t.getId(), "number", s(t.getNumber()), "attachments", notes);
    }

    private boolean contactHas(String contactId, String email) {
        if (contactId == null) return false;
        CrmContact c = store.mongo().findById(contactId, CrmContact.class);
        return c != null && c.getEmails().stream().anyMatch(x -> x.equalsIgnoreCase(email));
    }

    /** The ticket this message belongs to: by the message it replies to, else by the ticket number in the subject. */
    private CrmTicket threadTicket(String org, List<String> inReplyTo, List<String> refs, String subject) {
        Set<String> ids = new LinkedHashSet<>(inReplyTo); ids.addAll(refs);
        if (!ids.isEmpty()) {
            Inbound hit = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("messageId").in(ids).and("ticketId").ne(null)).with(Sort.by(Sort.Direction.DESC, "at")), Inbound.class);
            if (hit != null) { CrmTicket t = store.mongo().findOne(Query.query(Criteria.where("_id").is(hit.getTicketId()).and("organizationId").is(org)), CrmTicket.class); if (t != null) return t; }
        }
        Matcher m = NUMBER.matcher(subject);
        if (m.find()) return store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("number").is(m.group(1))), CrmTicket.class);
        return null;
    }

    @SuppressWarnings("unchecked")
    private List<String> attachments(String org, CrmTicket t, Object v) {
        List<String> notes = new ArrayList<>();
        if (!(v instanceof List<?> l)) return notes;
        int n = 0;
        for (Object o : l) {
            if (!(o instanceof Map<?, ?> m)) continue;
            String name = s(m.get("name")).replace('\\', '/'); name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "");
            if (name.isEmpty()) name = "attachment"; if (name.length() > 120) name = name.substring(0, 120);
            if (++n > MAX_FILES) { notes.add(name + ": skipped (more than " + MAX_FILES + " attachments)"); continue; }
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
            if (BLOCKED_EXT.contains(ext)) { notes.add(name + ": refused (file type not allowed)"); continue; }
            byte[] data;
            try { data = Base64.getDecoder().decode(s(m.get("base64"))); } catch (IllegalArgumentException e) { notes.add(name + ": refused (unreadable)"); continue; }
            if (data.length == 0) { notes.add(name + ": refused (empty)"); continue; }
            if (data.length > MAX_BYTES) { notes.add(name + ": refused (over 5 MB)"); continue; }
            FormScanner.Verdict verdict = FormScanner.Verdict.NOT_SCANNED;
            FormScanner sc = scanner.getIfAvailable();
            if (sc != null) { try { verdict = sc.scan(data); } catch (RuntimeException e) { verdict = FormScanner.Verdict.ERROR; } }
            if (verdict == FormScanner.Verdict.INFECTED) { notes.add(name + ": refused (malware found, not stored)"); continue; }
            TicketFile f = new TicketFile(); f.setOrganizationId(org); f.setTicketId(t.getId()); f.setName(name); f.setContentType(s(m.get("contentType")).isEmpty() ? "application/octet-stream" : s(m.get("contentType"))); f.setSize(data.length);
            f.setSha256(SignatureRules.sha256(new String(Base64.getEncoder().encode(data)))); f.setData(data); f.setAt(Instant.now());
            f.setState(verdict == FormScanner.Verdict.CLEAN ? "CLEAN" : "QUARANTINED");
            store.mongo().save(f);
            notes.add(name + ": " + ("CLEAN".equals(f.getState()) ? "scanned clean" : "kept in quarantine (no scan result), can't be opened"));
        }
        return notes;
    }

    // ── agent side ───────────────────────────────────────────────────────────
    public List<TicketFile> files(CrmContext.Ctx ctx, String ticketId) {
        store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, ticketId, "ticket");
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("ticketId").is(ticketId)).with(Sort.by("at")).limit(100), TicketFile.class);
    }

    public TicketFile file(CrmContext.Ctx ctx, String ticketId, String fileId) {
        store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, ticketId, "ticket");
        TicketFile f = store.mongo().findOne(Query.query(Criteria.where("_id").is(fileId).and("organizationId").is(ctx.org()).and("ticketId").is(ticketId)), TicketFile.class);
        if (f == null) throw CrmException.notFound("file");
        if (!"CLEAN".equals(f.getState())) throw CrmException.conflict("QUARANTINED", "This file hasn't been scanned clean, so it can't be opened.");
        return f;
    }
}
