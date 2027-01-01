package com.prowosma.backend.crm.support;

import com.prowosma.backend.config.TenantGate;
import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.crm.support.SupportAdmin.s;

/**
 * The customer portal. Customers are CRM contacts with their own login (never workspace members). A session token sent as X-Portal-Token
 * is the credential; every query is narrowed to the person's own contact id inside their own workspace, so one customer can't see another's tickets.
 */
@Service
public class SupportPortal {
    private final CrmStore store;
    private final SupportAdmin admin;
    private final CrmServiceDesk desk;
    private final PasswordEncoder encoder;

    private final MailGateway mail;
    @org.springframework.beans.factory.annotation.Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;

    public SupportPortal(CrmStore store, SupportAdmin admin, CrmServiceDesk desk, PasswordEncoder encoder, MailGateway mail) { this.store = store; this.admin = admin; this.desk = desk; this.encoder = encoder; this.mail = mail; }

    public record Who(String org, PortalUser user, Config config) {
        CrmContext.Ctx sys() { return new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN); }
    }

    // ── sign-in ──────────────────────────────────────────────────────────────
    Config byKey(String key) {
        Config c = key == null || key.length() < 16 ? null : store.mongo().findOne(Query.query(Criteria.where("portalKey").is(key).and("portalEnabled").is(true)), Config.class);
        if (c == null) throw CrmException.notFound("support portal");
        TenantGate.require(c.getId());
        return c;
    }

    public Map<String, Object> info(String key) { Config c = byKey(key); return Map.of("chatEnabled", c.isChatEnabled(), "chatbotEnabled", c.isChatbotEnabled(), "chatOpen", SupportChat.open(c.getChatHours(), Instant.now())); }

    private static void checkPassword(String pw, String email) {
        if (pw.length() < 10 || pw.length() > 128) throw CrmException.invalid("Choose a password of 10 to 128 characters.");
        if (pw.equalsIgnoreCase(email)) throw CrmException.invalid("The password can't be your e-mail address.");
    }

    /** Opens the invitation: the person chooses a password and is signed in. */
    public Map<String, Object> activate(String key, String inviteToken, String password) {
        Config c = byKey(key);
        PortalUser u = inviteToken == null || inviteToken.length() < 20 ? null : store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.getId()).and("inviteHash").is(SignatureRules.sha256(inviteToken))), PortalUser.class);
        if (u == null || u.getInviteExpiresAt() == null || u.getInviteExpiresAt().isBefore(Instant.now()) || !"INVITED".equals(u.getStatus())) throw new CrmException(org.springframework.http.HttpStatus.GONE, "INVITE_INVALID", "This invitation has expired or was already used. Ask your support contact for a new one.");
        checkPassword(s(password), u.getEmail());
        u.setPasswordHash(encoder.encode(password)); u.setStatus("ACTIVE"); u.setInviteHash(null); u.setInviteExpiresAt(null); u.setFailedLogins(0);
        return open(u);
    }

    /**
     * Sends a password-reset link. The answer is always the same, so nobody can find out which addresses have a login. At most one link per person every
     * 10 minutes; the link works for one hour and once.
     */
    public Map<String, Object> forgot(String key, String email) {
        Config c = byKey(key);
        String e = s(email).toLowerCase(Locale.ROOT);
        PortalUser u = e.isEmpty() ? null : store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.getId()).and("email").is(e)), PortalUser.class);
        if (u != null && "ACTIVE".equals(u.getStatus()) && (u.getResetSentAt() == null || u.getResetSentAt().isBefore(Instant.now().minus(10, ChronoUnit.MINUTES)))) {
            CrmContact contact = store.mongo().findById(u.getContactId(), CrmContact.class);
            if (contact == null || !contact.isUnsubscribed()) {
                String tok = SupportAdmin.token();
                u.setResetHash(SignatureRules.sha256(tok)); u.setResetExpiresAt(Instant.now().plus(1, ChronoUnit.HOURS)); u.setResetSentAt(Instant.now());
                store.mongo().save(u);
                String link = frontendUrl + "/support-portal/" + c.getPortalKey() + "?reset=" + tok;
                String html = "<div style=\"font-family:sans-serif;max-width:560px\"><p>Someone asked to reset the password for your support portal login.</p><p><a href=\"" + link + "\">Choose a new password</a></p><p style=\"color:#666\">The link works for one hour. If you didn't ask for this, ignore this e-mail; your password has not changed.</p></div>";
                try { mail.send(u.getEmail(), contact == null ? u.getEmail() : contact.getDisplayName(), "Reset your support portal password", html); } catch (RuntimeException ex) { /* the answer stays the same */ }
            }
        }
        return Map.of("ok", true, "message", "If that address has a login, a reset link is on its way.");
    }

    /** Sets a new password from the reset link, ends every open session of that person and signs them in. */
    public Map<String, Object> reset(String key, String token, String password) {
        Config c = byKey(key);
        PortalUser u = token == null || token.length() < 20 ? null : store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.getId()).and("resetHash").is(SignatureRules.sha256(token))), PortalUser.class);
        if (u == null || u.getResetExpiresAt() == null || u.getResetExpiresAt().isBefore(Instant.now()) || !"ACTIVE".equals(u.getStatus())) throw new CrmException(org.springframework.http.HttpStatus.GONE, "RESET_INVALID", "This reset link has expired or was already used. Ask for a new one.");
        checkPassword(s(password), u.getEmail());
        u.setPasswordHash(encoder.encode(password)); u.setResetHash(null); u.setResetExpiresAt(null); u.setFailedLogins(0); u.setLockedUntil(null);
        store.mongo().remove(Query.query(Criteria.where("portalUserId").is(u.getId())), Session.class);
        return open(u);
    }

    public Map<String, Object> login(String key, String email, String password) {
        Config c = byKey(key);
        String e = s(email).toLowerCase(Locale.ROOT);
        PortalUser u = e.isEmpty() ? null : store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.getId()).and("email").is(e)), PortalUser.class);
        CrmException bad = new CrmException(org.springframework.http.HttpStatus.UNAUTHORIZED, "BAD_LOGIN", "That e-mail and password don't match.");
        if (u == null || u.getPasswordHash() == null || !"ACTIVE".equals(u.getStatus())) { encoder.matches(s(password), "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5BGRXgNpyRIWzmPK3W6a5PRrVG0Wm"); throw bad; }
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(Instant.now())) throw new CrmException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "LOCKED", "Too many wrong attempts. Try again in a few minutes.");
        if (!encoder.matches(s(password), u.getPasswordHash())) {
            u.setFailedLogins(u.getFailedLogins() + 1);
            if (u.getFailedLogins() >= 5) { u.setLockedUntil(Instant.now().plus(15, ChronoUnit.MINUTES)); u.setFailedLogins(0); }
            store.mongo().save(u);
            throw bad;
        }
        u.setFailedLogins(0); u.setLockedUntil(null);
        return open(u);
    }

    private Map<String, Object> open(PortalUser u) {
        u.setLastLoginAt(Instant.now());
        store.mongo().save(u);
        String tok = SupportAdmin.token();
        Session s = new Session(); s.setId(SignatureRules.sha256(tok)); s.setOrganizationId(u.getOrganizationId()); s.setPortalUserId(u.getId()); s.setExpiresAt(Instant.now().plus(12, ChronoUnit.HOURS));
        store.mongo().save(s);
        CrmContact c = store.mongo().findById(u.getContactId(), CrmContact.class);
        return Map.of("token", tok, "email", u.getEmail(), "name", c == null ? u.getEmail() : s(c.getDisplayName()), "expiresAt", s.getExpiresAt().toString());
    }

    public void logout(String token) { if (token != null) store.mongo().remove(Query.query(Criteria.where("_id").is(SignatureRules.sha256(token))), Session.class); }

    /** Resolves a session token to the person; refuses an expired session, a disabled person, or a suspended workspace. */
    public Who who(String key, String token) {
        Config c = byKey(key);
        Session s = token == null || token.length() < 20 ? null : store.mongo().findById(SignatureRules.sha256(token), Session.class);
        if (s == null || !s.getOrganizationId().equals(c.getId()) || s.getExpiresAt().isBefore(Instant.now())) throw new CrmException(org.springframework.http.HttpStatus.UNAUTHORIZED, "SIGNED_OUT", "Please sign in again.");
        PortalUser u = store.mongo().findById(s.getPortalUserId(), PortalUser.class);
        if (u == null || !"ACTIVE".equals(u.getStatus()) || !u.getOrganizationId().equals(c.getId())) throw new CrmException(org.springframework.http.HttpStatus.UNAUTHORIZED, "SIGNED_OUT", "Please sign in again.");
        return new Who(c.getId(), u, c);
    }

    // ── tickets ──────────────────────────────────────────────────────────────
    private Map<String, Object> ticketView(CrmTicket t, boolean full, Who w) {
        String me = w.user().getEmail();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("number", t.getNumber()); m.put("subject", t.getSubject()); m.put("status", t.getStatus()); m.put("priority", t.getPriority()); m.put("category", t.getCategory()); m.put("createdAt", t.getCreatedAt()); m.put("updatedAt", t.getUpdatedAt());
        if (full) {
            m.put("description", t.getDescription());
            m.put("resolution", "RESOLVED".equals(t.getStatus()) || "CLOSED".equals(t.getStatus()) ? t.getResolution() : null);
            List<Map<String, Object>> cs = new ArrayList<>();
            for (CrmTicket.Comment c : t.getComments()) if (!c.isInternal()) cs.add(Map.of("id", c.getId(), "from", s(c.getAuthor()).equalsIgnoreCase("customer:" + me) ? "YOU" : s(c.getAuthor()).startsWith("customer:") ? "COLLEAGUE" : "SUPPORT", "body", c.getBody(), "at", c.getAt()));
            m.put("comments", cs);
        }
        return m;
    }

    /** The contacts whose requests this person may see: only their own, or all colleagues at their company when the admin allowed it. */
    private List<String> visibleContacts(Who w) {
        List<String> ids = new ArrayList<>(List.of(w.user().getContactId()));
        if (!w.user().isSeeCompany()) return ids;
        CrmContact me = store.mongo().findById(w.user().getContactId(), CrmContact.class);
        if (me == null || me.getCompanyIds().isEmpty()) return ids;
        for (CrmContact o : store.mongo().find(Query.query(Criteria.where("organizationId").is(w.org()).and("companyIds").in(me.getCompanyIds())).limit(2000), CrmContact.class)) if (!ids.contains(o.getId())) ids.add(o.getId());
        return ids;
    }

    private CrmTicket own(Who w, String id) {
        CrmTicket t = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(w.org()).and("contactId").in(visibleContacts(w)).and("archived").is(false)), CrmTicket.class);
        if (t == null) throw CrmException.notFound("request");
        return t;
    }

    public List<Map<String, Object>> tickets(Who w) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmTicket t : store.mongo().find(Query.query(Criteria.where("organizationId").is(w.org()).and("contactId").in(visibleContacts(w)).and("archived").is(false)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), CrmTicket.class)) out.add(ticketView(t, false, w));
        return out;
    }

    public Map<String, Object> ticket(Who w, String id) { return ticketView(own(w, id), true, w); }

    private CrmTicket open(Who w, String subject, String description, String priority, String category, Map<String, Object> extra) {
        CrmContact contact = store.mongo().findById(w.user().getContactId(), CrmContact.class);
        if (contact == null || !w.org().equals(contact.getOrganizationId())) throw CrmException.notFound("contact");
        long lastHour = store.mongo().count(Query.query(Criteria.where("organizationId").is(w.org()).and("contactId").is(contact.getId()).and("createdAt").gte(Instant.now().minus(1, ChronoUnit.HOURS))), CrmTicket.class);
        if (lastHour >= 10) throw CrmException.conflict("TOO_MANY", "You've sent several requests in the last hour. We'll reply to those first.");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", subject); body.put("description", description); body.put("priority", priority); body.put("channel", "PORTAL"); body.put("contactId", contact.getId());
        if (category != null && !category.isBlank()) body.put("category", category);
        CrmDeskConfig dc = store.mongo().findById(w.org(), CrmDeskConfig.class);
        if (dc != null && dc.getWebDefaultAssignee() != null && !dc.getWebDefaultAssignee().isBlank()) body.put("ownerEmail", dc.getWebDefaultAssignee());
        if (contact.getPrimaryCompanyId() != null) body.put("companyId", contact.getPrimaryCompanyId());
        Map<String, Object> cf = new LinkedHashMap<>(); cf.put("requesterEmail", w.user().getEmail()); cf.put("requesterName", s(contact.getDisplayName())); if (extra != null) cf.putAll(extra);
        body.put("customFields", cf);
        return desk.create(w.sys(), body);
    }

    public Map<String, Object> raise(Who w, Map<String, Object> b) {
        String subject = s(b.get("subject")), msg = s(b.get("description"));
        if (subject.isEmpty() || subject.length() > 200) throw CrmException.invalid("Add a subject of up to 200 characters.");
        if (msg.isEmpty() || msg.length() > 5000) throw CrmException.invalid("Describe the problem in up to 5,000 characters.");
        String pr = s(b.get("priority")).isEmpty() ? "MEDIUM" : s(b.get("priority")).toUpperCase(Locale.ROOT);
        if (!Set.of("LOW", "MEDIUM", "HIGH").contains(pr)) throw CrmException.invalid("Choose LOW, MEDIUM or HIGH. Urgent issues are set by the support team.");
        return ticketView(open(w, subject, msg, pr, null, null), true, w);
    }

    /** A customer reply. It reopens a ticket that was waiting on them or already resolved, and is never counted as the agent's first response. */
    public Map<String, Object> reply(Who w, String id, String body) {
        CrmTicket t = own(w, id);
        if (s(body).isEmpty() || body.length() > 5000) throw CrmException.invalid("Write a message of up to 5,000 characters.");
        if ("CLOSED".equals(t.getStatus())) throw CrmException.conflict("CLOSED", "This request is closed. Please raise a new one.");
        CrmTicket.Comment c = new CrmTicket.Comment();
        c.setId(UUID.randomUUID().toString().substring(0, 8)); c.setAuthor("customer:" + w.user().getEmail()); c.setBody(body.trim()); c.setInternal(false); c.setAt(Instant.now());
        t.getComments().add(c);
        store.save(t, w.sys(), null);
        if (Set.of("WAITING_CUSTOMER", "RESOLVED").contains(t.getStatus())) desk.setStatus(w.sys(), id, "OPEN", null);
        return ticketView(own(w, id), true, w);
    }

    // ── catalog and articles ─────────────────────────────────────────────────
    public List<Map<String, Object>> catalog(Who w) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CatalogItem i : store.mongo().find(Query.query(Criteria.where("organizationId").is(w.org()).and("archived").is(false).and("status").is("ACTIVE")).with(Sort.by("name")).limit(300), CatalogItem.class))
            out.add(Map.of("id", i.getId(), "name", i.getName(), "description", s(i.getDescription()), "category", s(i.getCategory()), "fields", i.getFields()));
        return out;
    }

    public Map<String, Object> request(Who w, String itemId, Map<String, Object> answers) {
        CatalogItem i = store.mongo().findOne(Query.query(Criteria.where("_id").is(itemId).and("organizationId").is(w.org()).and("archived").is(false).and("status").is("ACTIVE")), CatalogItem.class);
        if (i == null) throw CrmException.notFound("service");
        StringBuilder d = new StringBuilder(); Map<String, Object> kept = new LinkedHashMap<>();
        for (Field f : i.getFields()) {
            String v = s(answers == null ? null : answers.get(f.getKey()));
            if (v.isEmpty()) { if (f.isRequired()) throw CrmException.invalid("Please answer: " + f.getLabel()); continue; }
            if (v.length() > 1000) throw CrmException.invalid("The answer to '" + f.getLabel() + "' is too long.");
            if ("NUMBER".equals(f.getType())) { try { new java.math.BigDecimal(v); } catch (NumberFormatException e) { throw CrmException.invalid("'" + f.getLabel() + "' must be a number."); } }
            if ("CHOICE".equals(f.getType()) && !f.getOptions().contains(v)) throw CrmException.invalid("Choose one of the listed options for '" + f.getLabel() + "'.");
            d.append(f.getLabel()).append(": ").append(v).append("\n"); kept.put(f.getKey(), v);
        }
        Map<String, Object> extra = new LinkedHashMap<>(); extra.put("catalogItemId", i.getId()); extra.put("catalogItem", i.getName()); extra.put("answers", kept);
        CrmTicket t = open(w, "Request: " + i.getName(), d.length() == 0 ? "Service request: " + i.getName() : d.toString().trim(), i.getDefaultPriority(), i.getCategory(), extra);
        return ticketView(t, true, w);
    }

    public List<Map<String, Object>> articles(Who w, String q) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmArticle a : publishedArticles(w.org())) {
            if (!s(q).isEmpty() && !(s(a.getTitle()) + " " + s(a.getBody())).toLowerCase(Locale.ROOT).contains(q.trim().toLowerCase(Locale.ROOT))) continue;
            out.add(Map.of("id", a.getId(), "title", s(a.getTitle()), "category", s(a.getCategory()), "body", s(a.getBody())));
            if (out.size() >= 50) break;
        }
        return out;
    }

    List<CrmArticle> publishedArticles(String org) {
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("archived").is(false).and("status").is("PUBLISHED").and("visibility").is("PORTAL")).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(500), CrmArticle.class);
    }
}
