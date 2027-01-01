package com.prowosma.backend.crm.support;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/** SUP-010 settings an admin controls: portal / chat / bot / mailbox switches, portal invitations, the service catalog, and e-mailing feedback links. */
@Service
public class SupportAdmin {
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Set<String> CATALOG_FIELDS = Set.of("name", "description", "category", "defaultPriority", "fields");
    private final CrmStore store;
    private final CrmAudit audit;
    private final MailGateway mail;
    private final CrmDeskPlus plus;
    private final CrmServiceDesk desk;
    private final PasswordEncoder encoder;
    @Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;

    public SupportAdmin(CrmStore store, CrmAudit audit, MailGateway mail, CrmDeskPlus plus, CrmServiceDesk desk, PasswordEncoder encoder) {
        this.store = store; this.audit = audit; this.mail = mail; this.plus = plus; this.desk = desk; this.encoder = encoder;
    }

    static String token() { byte[] b = new byte[32]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    PasswordEncoder encoder() { return encoder; }

    // ── settings ─────────────────────────────────────────────────────────────
    public Config config(String org) {
        Config c = store.mongo().findById(org, Config.class);
        if (c == null) { c = new Config(); c.setId(org); }
        return c;
    }

    /** What the settings screen shows. The connector that would read the mailbox is not built, and the view says so. */
    public Map<String, Object> view(Config c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("portalEnabled", c.isPortalEnabled()); m.put("portalPath", c.getPortalKey() == null ? null : "/support-portal/" + c.getPortalKey());
        m.put("chatEnabled", c.isChatEnabled()); m.put("chatbotEnabled", c.isChatbotEnabled());
        m.put("mailboxAddress", c.getMailboxAddress()); m.put("mailboxProvider", c.getMailboxProvider());
        m.put("inboundEnabled", c.isInboundEnabled()); m.put("inboundPath", c.getInboundKey() == null ? null : "/api/public/crm/inbound/" + c.getInboundKey() + "/messages");
        m.put("allowedSendAs", c.getAllowedSendAs()); m.put("changeApprovers", c.getChangeApprovers()); m.put("highRiskApprovalsRequired", c.getHighRiskApprovalsRequired());
        m.put("freezeWindows", c.getFreezeWindows()); m.put("chatHours", c.getChatHours());
        SupportMailbox.Conn mc = c.getId() == null ? null : store.mongo().findById(c.getId(), SupportMailbox.Conn.class);
        boolean imapOn = mc != null && mc.isEnabled() && "IMAP".equals(mc.getProvider());
        m.put("connectorStatus", imapOn ? (mc.getLastSuccessAt() != null && mc.getLastError() == null ? "CONNECTED" : "CONFIGURED") : "NOT_CONNECTED");
        m.put("connectorNote", imapOn ? "The mailbox is read directly (IMAP). Details are in the mailbox connection below."
            : "No mailbox is connected. Set up the mailbox connection below (any IMAP mailbox works), or let an approved mail relay post messages to the intake address. Create or authorise the mailbox yourself; nothing is created for you.");
        return m;
    }

    private List<String> emails(Object v, String what, int max) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) {
            String e = s(o).toLowerCase(Locale.ROOT);
            if (e.isEmpty()) continue;
            if (!EMAIL.matcher(e).matches()) throw CrmException.invalid("'" + e + "' isn't an e-mail address (" + what + ").");
            if (!out.contains(e)) out.add(e);
        }
        if (out.size() > max) throw CrmException.invalid("At most " + max + " addresses for " + what + ".");
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Freeze> freezes(Object o) {
        List<Freeze> out = new ArrayList<>();
        if (o == null) return out;
        if (!(o instanceof List<?> l)) throw CrmException.invalid("Freeze windows must be a list.");
        if (l.size() > 50) throw CrmException.invalid("At most 50 freeze windows.");
        for (Object x : l) {
            if (!(x instanceof Map<?, ?> m)) throw CrmException.invalid("Each freeze window needs a start, an end and a reason.");
            Freeze f = new Freeze(); f.setStart(s(m.get("start"))); f.setEnd(s(m.get("end"))); f.setReason(s(m.get("reason")));
            try { if (!java.time.Instant.parse(f.getEnd()).isAfter(java.time.Instant.parse(f.getStart()))) throw CrmException.invalid("A freeze must end after it starts."); }
            catch (java.time.format.DateTimeParseException e) { throw CrmException.invalid("Freeze start and end must be date-times such as 2027-03-28T00:00:00Z."); }
            if (f.getReason().isEmpty() || f.getReason().length() > 200) throw CrmException.invalid("Give each freeze a reason of up to 200 characters.");
            out.add(f);
        }
        return out;
    }

    static ChatHours hours(Object o) {
        if (o == null || (o instanceof Map<?, ?> e && e.isEmpty())) return null;
        if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("Chat hours must have days, from, to and a time zone.");
        ChatHours h = new ChatHours();
        if (!(m.get("days") instanceof List<?> ds) || ds.isEmpty()) throw CrmException.invalid("Pick at least one day (1 = Monday to 7 = Sunday).");
        for (Object d : ds) { int n; try { n = Integer.parseInt(s(d)); } catch (NumberFormatException e) { throw CrmException.invalid("Days are numbers from 1 to 7."); } if (n < 1 || n > 7) throw CrmException.invalid("Days are numbers from 1 to 7."); if (!h.getDays().contains(n)) h.getDays().add(n); }
        h.setFrom(s(m.get("from"))); h.setTo(s(m.get("to")));
        try { java.time.LocalTime f = java.time.LocalTime.parse(h.getFrom()), t = java.time.LocalTime.parse(h.getTo()); if (!t.isAfter(f)) throw CrmException.invalid("Closing time must be after opening time."); }
        catch (java.time.format.DateTimeParseException e) { throw CrmException.invalid("Times look like 09:00."); }
        h.setZone(s(m.get("zone")));
        try { java.time.ZoneId.of(h.getZone()); } catch (RuntimeException e) { throw CrmException.invalid("Unknown time zone. Use one like Asia/Kolkata."); }
        String msg = s(m.get("closedMessage")); if (msg.length() > 300) throw CrmException.invalid("The closed message is at most 300 characters.");
        h.setClosedMessage(msg.isEmpty() ? null : msg);
        return h;
    }

    public Map<String, Object> saveConfig(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change support portal settings.");
        Config c = config(ctx.org());
        Map<String, Object> out = new LinkedHashMap<>();
        if (b.get("portalEnabled") instanceof Boolean x) { c.setPortalEnabled(x); if (x && c.getPortalKey() == null) c.setPortalKey(token().substring(0, 24)); }
        if (b.get("chatEnabled") instanceof Boolean x) { if (x && !c.isPortalEnabled() && !Boolean.TRUE.equals(b.get("portalEnabled"))) throw CrmException.invalid("Live chat runs inside the portal. Turn the portal on first."); c.setChatEnabled(x); }
        if (b.get("chatbotEnabled") instanceof Boolean x) { if (x && !c.isChatEnabled() && !Boolean.TRUE.equals(b.get("chatEnabled"))) throw CrmException.invalid("The chatbot is part of live chat. Turn chat on first."); c.setChatbotEnabled(x); }
        if (!c.isChatEnabled()) c.setChatbotEnabled(false);
        if (b.containsKey("mailboxAddress")) {
            String a = s(b.get("mailboxAddress")).toLowerCase(Locale.ROOT);
            if (!a.isEmpty() && !EMAIL.matcher(a).matches()) throw CrmException.invalid("The support mailbox must be an e-mail address.");
            if (!a.equals(s(c.getMailboxAddress()))) { c.setInboundEnabled(false); c.setInboundSecretHash(null); }   // a new address needs intake switched on again, with a new secret
            c.setMailboxAddress(a.isEmpty() ? null : a);
        }
        if (b.containsKey("mailboxProvider")) { String p = s(b.get("mailboxProvider")).toUpperCase(Locale.ROOT); if (!p.isEmpty() && !Set.of("GOOGLE", "MICROSOFT", "OTHER").contains(p)) throw CrmException.invalid("Provider is GOOGLE, MICROSOFT or OTHER."); c.setMailboxProvider(p.isEmpty() ? null : p); }
        if (b.containsKey("allowedSendAs")) c.setAllowedSendAs(emails(b.get("allowedSendAs"), "send-as", 10));
        if (b.containsKey("changeApprovers")) c.setChangeApprovers(emails(b.get("changeApprovers"), "change approvers", 30));
        if (b.containsKey("highRiskApprovalsRequired")) { int n; try { n = Integer.parseInt(s(b.get("highRiskApprovalsRequired"))); } catch (NumberFormatException e) { throw CrmException.invalid("Approvals must be a whole number."); } if (n < 1 || n > 5) throw CrmException.invalid("High-risk changes need between 1 and 5 approvals."); c.setHighRiskApprovalsRequired(n); }
        if (b.containsKey("freezeWindows")) c.setFreezeWindows(freezes(b.get("freezeWindows")));
        if (b.containsKey("chatHours")) c.setChatHours(hours(b.get("chatHours")));
        if (b.get("inboundEnabled") instanceof Boolean x) {
            if (x) {
                if (c.getMailboxAddress() == null) throw CrmException.invalid("Enter the support mailbox address first. Nothing is created for you: the mailbox must be set up and authorised separately.");
                if (c.getInboundKey() == null) c.setInboundKey(token().substring(0, 24));
                if (c.getInboundSecretHash() == null) { String secret = token(); c.setInboundSecretHash(SignatureRules.sha256(secret)); out.put("inboundSecret", secret); }   // shown once
            }
            c.setInboundEnabled(x);
        }
        if (Boolean.TRUE.equals(b.get("rotateInboundSecret"))) {
            if (c.getInboundKey() == null) throw CrmException.invalid("Turn mail intake on first.");
            String secret = token(); c.setInboundSecretHash(SignatureRules.sha256(secret)); out.put("inboundSecret", secret);
        }
        c.setUpdatedBy(ctx.email());
        store.mongo().save(c);
        audit.record(ctx, "UPDATE", "SUPPORT_CONFIG", ctx.org(), Map.of("config", Arrays.asList(null, "changed")), null);
        out.putAll(view(c));
        return out;
    }

    // ── portal people ────────────────────────────────────────────────────────
    public List<Map<String, Object>> portalUsers(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.TICKET, CrmAction.UPDATE);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PortalUser u : store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(Sort.by("createdAt")).limit(500), PortalUser.class)) out.add(userView(u));
        return out;
    }
    private Map<String, Object> userView(PortalUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId()); m.put("contactId", u.getContactId()); m.put("email", u.getEmail()); m.put("status", u.getStatus()); m.put("lastLoginAt", u.getLastLoginAt()); m.put("seeCompany", u.isSeeCompany()); m.put("createdAt", u.getCreatedAt());
        return m;
    }

    /** Invites a contact. The link is returned once to the admin and e-mailed to the contact; only its hash is kept. */
    public Map<String, Object> invite(CrmContext.Ctx ctx, String contactId, String email) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can invite portal users.");
        Config c = config(ctx.org());
        if (!c.isPortalEnabled()) throw CrmException.conflict("PORTAL_OFF", "Turn the customer portal on first.");
        CrmContact contact = store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, contactId, "contact");
        String e = s(email).isEmpty() ? (contact.getEmails().isEmpty() ? "" : contact.getEmails().get(0)) : s(email);
        e = e.toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(e).matches()) throw CrmException.invalid("This contact has no e-mail address to invite.");
        final String fe = e;
        if (contact.getEmails().stream().noneMatch(x -> x.equalsIgnoreCase(fe))) throw CrmException.invalid("That address isn't one of this contact's e-mail addresses.");
        PortalUser u = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org()).and("email").is(e)), PortalUser.class);
        if (u != null && !u.getContactId().equals(contactId)) throw CrmException.conflict("EMAIL_TAKEN", "Another contact already has a portal login with this address.");
        if (u != null && "ACTIVE".equals(u.getStatus())) throw CrmException.conflict("ALREADY_ACTIVE", "This person already has a portal login.");
        if (u == null) { u = new PortalUser(); u.setOrganizationId(ctx.org()); u.setContactId(contactId); u.setEmail(e); u.setCreatedAt(Instant.now()); }
        String tok = token();
        u.setStatus("INVITED"); u.setInviteHash(SignatureRules.sha256(tok)); u.setInviteExpiresAt(Instant.now().plus(7, ChronoUnit.DAYS));
        store.mongo().save(u);
        String path = "/support-portal/" + c.getPortalKey() + "?invite=" + tok;
        boolean emailed = false;
        if (!contact.isUnsubscribed()) {
            String html = "<div style=\"font-family:sans-serif;max-width:560px\"><p>You've been invited to the support portal, where you can raise requests and follow them.</p><p><a href=\"" + frontendUrl + path + "\">Set your password</a></p><p style=\"color:#666\">The link works for 7 days.</p></div>";
            try { emailed = mail.send(e, contact.getDisplayName(), "Your support portal invitation", html); } catch (RuntimeException ex) { emailed = false; }
        }
        audit.record(ctx, "INVITE", "PORTAL_USER", u.getId(), Map.of("email", Arrays.asList(null, e)), null);
        return Map.of("id", u.getId(), "email", e, "emailed", emailed, "path", path, "expiresAt", u.getInviteExpiresAt().toString());
    }

    public Map<String, Object> companyView(CrmContext.Ctx ctx, String id, boolean on) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change what a portal user sees.");
        PortalUser u = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), PortalUser.class);
        if (u == null) throw CrmException.notFound("portal user");
        u.setSeeCompany(on); store.mongo().save(u);
        audit.record(ctx, "UPDATE", "PORTAL_USER", id, Map.of("seeCompany", Arrays.asList(!on, on)), null);
        return Map.of("id", id, "seeCompany", on);
    }

    public Map<String, Object> disableUser(CrmContext.Ctx ctx, String id, boolean disable) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change portal users.");
        PortalUser u = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), PortalUser.class);
        if (u == null) throw CrmException.notFound("portal user");
        u.setStatus(disable ? "DISABLED" : (u.getPasswordHash() == null ? "INVITED" : "ACTIVE"));
        store.mongo().save(u);
        if (disable) store.mongo().remove(Query.query(Criteria.where("organizationId").is(ctx.org()).and("portalUserId").is(id)), Session.class);
        audit.record(ctx, disable ? "DISABLE" : "ENABLE", "PORTAL_USER", id, Map.of("status", Arrays.asList(null, u.getStatus())), null);
        return userView(u);
    }

    // ── service catalog ──────────────────────────────────────────────────────
    public List<CatalogItem> catalog(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.TICKET, CrmAction.READ);
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)).with(Sort.by("name")).limit(300), CatalogItem.class);
    }

    @SuppressWarnings("unchecked")
    static List<Field> parseFields(Object v) {
        List<Field> out = new ArrayList<>(); Set<String> keys = new HashSet<>();
        if (v instanceof List<?> l) {
            if (l.size() > 20) throw CrmException.invalid("At most 20 questions per catalog item.");
            for (Object o : l) {
                if (!(o instanceof Map<?, ?> m)) continue;
                Field f = new Field();
                f.setLabel(s(m.get("label")));
                f.setKey(s(m.get("key")).isEmpty() ? f.getLabel().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "") : s(m.get("key")));
                if (f.getLabel().isEmpty() || f.getLabel().length() > 100 || f.getKey().isEmpty() || !keys.add(f.getKey())) throw CrmException.invalid("Each question needs its own label of up to 100 characters.");
                String t = s(m.get("type")).isEmpty() ? "TEXT" : s(m.get("type")).toUpperCase(Locale.ROOT);
                if (!Set.of("TEXT", "NUMBER", "CHOICE").contains(t)) throw CrmException.invalid("A question's type is TEXT, NUMBER or CHOICE.");
                f.setType(t); f.setRequired(Boolean.TRUE.equals(m.get("required")));
                if (m.get("options") instanceof List<?> ol) for (Object x : ol) if (!s(x).isEmpty()) f.getOptions().add(s(x));
                if ("CHOICE".equals(t) && (f.getOptions().size() < 2 || f.getOptions().size() > 30)) throw CrmException.invalid("A choice question needs 2 to 30 options.");
                out.add(f);
            }
        }
        return out;
    }

    private void checkItem(CatalogItem i) {
        if (s(i.getName()).isEmpty() || i.getName().length() > 120) throw CrmException.invalid("Give the catalog item a name of up to 120 characters.");
        i.setName(i.getName().trim());
        if (!CrmServiceDesk.PRIORITIES.contains(i.getDefaultPriority())) throw CrmException.invalid("Priority is LOW, MEDIUM, HIGH or URGENT.");
        if (s(i.getDescription()).length() > 2000) throw CrmException.invalid("Keep the description under 2,000 characters.");
    }

    public CatalogItem createItem(CrmContext.Ctx ctx, Map<String, Object> body) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change the service catalog.");
        Map<String, Object> b = new LinkedHashMap<>(body); Object f = b.remove("fields");
        CatalogItem i = store.create(CatalogItem.class, b, Set.of("name", "description", "category", "defaultPriority"));
        i.setFields(parseFields(f)); checkItem(i);
        CatalogItem saved = store.insert(i, ctx, CrmObject.TICKET);
        audit.record(ctx, "CREATE", "CATALOG_ITEM", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CatalogItem updateItem(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change the service catalog.");
        CatalogItem i = store.load(CatalogItem.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "catalog item");
        Map<String, Object> b = new LinkedHashMap<>(body); Object f = b.remove("fields");
        Map<String, Object> changes = store.patch(i, b, Set.of("name", "description", "category", "defaultPriority"));
        if (body.containsKey("fields")) i.setFields(parseFields(f));
        if (body.get("status") != null) { String st = s(body.get("status")).toUpperCase(Locale.ROOT); if (!Set.of("ACTIVE", "RETIRED").contains(st)) throw CrmException.invalid("Status is ACTIVE or RETIRED."); i.setStatus(st); }
        checkItem(i);
        CatalogItem saved = store.save(i, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        audit.record(ctx, "UPDATE", "CATALOG_ITEM", id, changes.isEmpty() ? Map.of("item", Arrays.asList(null, "changed")) : changes, null);
        return saved;
    }

    // ── e-mailed feedback links ──────────────────────────────────────────────
    /** E-mails the customer the one-time rating link. Refused if they have unsubscribed or have no address; nothing is noted unless the mail went. */
    public Map<String, Object> emailFeedback(CrmContext.Ctx ctx, String ticketId) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, ticketId, "ticket");
        String to = null, name = null;
        if (t.getContactId() != null) {
            CrmContact c = store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, t.getContactId(), "contact");
            if (c.isUnsubscribed()) throw CrmException.conflict("UNSUBSCRIBED", "This contact has asked not to be e-mailed.");
            if (!c.getEmails().isEmpty()) { to = c.getEmails().get(0); name = c.getDisplayName(); }
        }
        if (to == null) { Object r = t.getCustomFields().get("requesterEmail"); if (r != null && EMAIL.matcher(s(r)).matches()) { to = s(r); Object n = t.getCustomFields().get("requesterName"); name = n == null ? null : s(n); } }
        if (to == null) throw CrmException.invalid("This ticket has no customer e-mail address.");
        Map<String, Object> link = plus.csatLink(ctx, ticketId);
        String url = frontendUrl + link.get("path");
        String html = "<div style=\"font-family:sans-serif;max-width:560px\"><p>Your request " + esc(t.getNumber()) + " (" + esc(t.getSubject()) + ") has been handled. How did we do?</p><p><a href=\"" + esc(url) + "\">Rate the support you received</a></p><p style=\"color:#666\">The link works once and expires in 30 days.</p></div>";
        boolean ok;
        try { ok = mail.send(to, name, "How did we do? " + t.getNumber(), html); } catch (RuntimeException e) { ok = false; }
        if (!ok) throw new CrmException(org.springframework.http.HttpStatus.BAD_GATEWAY, "MAIL_NOT_SENT", "The e-mail couldn't be sent, so nothing was recorded. Check the mail settings and try again.");
        desk.comment(ctx, ticketId, "Feedback link e-mailed to " + to + ".", true);
        audit.record(ctx, "EMAIL", "TICKET", ticketId, Map.of("feedbackTo", Arrays.asList(null, to)), null);
        return Map.of("emailed", true, "to", to);
    }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }
}
