package com.prowosma.backend.crm.support;

import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.crm.app.CrmStore;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.support.SupportModels.Config;
import com.prowosma.backend.service.FieldEncryptionService;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.*;

import static com.prowosma.backend.crm.support.SupportAdmin.s;

/**
 * Support mailbox connection. Which mailbox is read is a setting, not code: the provider is chosen per workspace ({@code IMAP} reads a mailbox itself,
 * {@code WEBHOOK} leaves delivery to an outside relay that posts to the intake address, {@code NONE} is off). Any ordinary mailbox with IMAP works, free ones
 * included; switching later means changing these settings and nothing else. The password is encrypted at rest, is never returned, and is only ever entered by
 * the workspace admin on the settings screen. Nothing creates a mailbox, and nothing is sent from here.
 */
@Service
public class SupportMailbox {
    private static final Logger log = LoggerFactory.getLogger(SupportMailbox.class);
    static final int BATCH = 25, MIN_MINUTES = 2, MAX_MINUTES = 60;
    static final Set<String> PROVIDERS = Set.of("NONE", "WEBHOOK", "IMAP");

    @Data @Document(collection = "crm_mailbox_conn")
    public static class Conn {
        @Id private String id;
        private String provider = "NONE";
        private String host; private int port = 993; private String security = "SSL";
        private String username; private String folder = "INBOX";
        @com.fasterxml.jackson.annotation.JsonIgnore private String passwordEnc;
        private boolean enabled; private int intervalMinutes = 5;
        private Instant nextPollAt, lastPollAt, lastSuccessAt; private String lastResult, lastError; private int lastRead, failures;
        private long totalRead, totalTickets, totalReplies;
        private String updatedBy;
    }

    private final CrmStore store; private final SupportAdmin admin; private final SupportInbound inbound; private final FieldEncryptionService crypto; private final OutboundHttp.Dns dns;
    private final List<MailboxProvider> providerList;
    private final Providers providers = new Providers();
    /** Looked up by id when used, so a provider can be added or replaced without touching this class. */
    private final class Providers { boolean containsKey(String id) { return get(id) != null; } MailboxProvider get(String id) { for (MailboxProvider p : providerList) if (id.equals(p.id())) return p; return null; } }

    public SupportMailbox(CrmStore store, SupportAdmin admin, SupportInbound inbound, FieldEncryptionService crypto, OutboundHttp.Dns dns, List<MailboxProvider> list) {
        this.store = store; this.admin = admin; this.inbound = inbound; this.crypto = crypto; this.dns = dns;
        this.providerList = list;
    }

    public Conn conn(String org) { Conn c = store.mongo().findById(org, Conn.class); if (c == null) { c = new Conn(); c.setId(org); } return c; }

    public Map<String, Object> view(String org) {
        Conn c = conn(org); Config cfg = admin.config(org);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("provider", c.getProvider()); m.put("providers", List.of("NONE", "WEBHOOK", "IMAP"));
        m.put("host", c.getHost()); m.put("port", c.getPort()); m.put("security", c.getSecurity()); m.put("username", c.getUsername()); m.put("folder", c.getFolder());
        m.put("passwordSet", c.getPasswordEnc() != null); m.put("enabled", c.isEnabled()); m.put("intervalMinutes", c.getIntervalMinutes());
        m.put("mailboxAddress", cfg.getMailboxAddress());
        m.put("encryptionActive", crypto.isActive());
        m.put("lastPollAt", c.getLastPollAt()); m.put("lastSuccessAt", c.getLastSuccessAt()); m.put("lastResult", c.getLastResult()); m.put("lastError", c.getLastError());
        m.put("lastRead", c.getLastRead()); m.put("failures", c.getFailures()); m.put("totalRead", c.getTotalRead()); m.put("totalTickets", c.getTotalTickets()); m.put("totalReplies", c.getTotalReplies());
        m.put("note", "IMAP works with any mailbox that offers it, including free ones: create the mailbox yourself, turn on an app password if it uses two-step sign-in, and enter the details here. "
            + "To switch to another mailbox or provider later, change the host, user name and password (or the provider) here. Nothing is created or sent for you.");
        return m;
    }

    private InetAddress[] publicOnly(String host) {
        try {
            InetAddress[] all = dns.resolve(host);
            if (all == null || all.length == 0) throw CrmException.invalid("The mail server name doesn't resolve.");
            for (InetAddress a : all) if (com.prowosma.backend.integration.OutboundUrlPolicy.isInternal(a)) throw CrmException.invalid("That mail server name points to a private or internal address. Only public mail servers are allowed.");
            return all;
        } catch (UnknownHostException e) { throw CrmException.invalid("The mail server name doesn't resolve."); }
    }

    public Map<String, Object> save(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change the mailbox connection.");
        Conn c = conn(ctx.org());
        if (b.containsKey("provider")) { String p = s(b.get("provider")).toUpperCase(Locale.ROOT); if (!PROVIDERS.contains(p)) throw CrmException.invalid("Provider must be NONE, WEBHOOK or IMAP."); c.setProvider(p); }
        if (b.containsKey("host")) { String h = s(b.get("host")).toLowerCase(Locale.ROOT); if (!h.isEmpty() && !h.matches("[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])")) throw CrmException.invalid("That isn't a valid mail server name."); c.setHost(h.isEmpty() ? null : h); }
        if (b.get("port") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > 65535) throw CrmException.invalid("Port must be between 1 and 65535."); c.setPort(n.intValue()); }
        if (b.containsKey("security")) { String x = s(b.get("security")).toUpperCase(Locale.ROOT); if (!Set.of("SSL", "STARTTLS").contains(x)) throw CrmException.invalid("Security must be SSL or STARTTLS. Unencrypted connections aren't supported."); c.setSecurity(x); }
        if (b.containsKey("username")) { String u = s(b.get("username")); if (u.length() > 200) throw CrmException.invalid("User name is too long."); c.setUsername(u.isEmpty() ? null : u); }
        if (b.containsKey("folder")) { String f = s(b.get("folder")); if (f.length() > 100 || f.matches(".*[\\p{Cntrl}].*")) throw CrmException.invalid("Folder name isn't valid."); c.setFolder(f.isEmpty() ? "INBOX" : f); }
        if (b.get("intervalMinutes") instanceof Number n) { if (n.intValue() < MIN_MINUTES || n.intValue() > MAX_MINUTES) throw CrmException.invalid("Check every " + MIN_MINUTES + " to " + MAX_MINUTES + " minutes."); c.setIntervalMinutes(n.intValue()); }
        if (b.containsKey("password")) {
            String pw = s(b.get("password"));
            if (pw.isEmpty()) c.setPasswordEnc(null);
            else {
                if (!crypto.isActive()) throw CrmException.invalid("The server has no field-encryption key, so a mailbox password can't be stored safely. Ask the server owner to set one first.");
                if (pw.length() > 500) throw CrmException.invalid("Password is too long.");
                c.setPasswordEnc(crypto.encrypt(pw));
            }
        }
        if ("NONE".equals(c.getProvider())) c.setEnabled(false);
        if (b.get("enabled") instanceof Boolean on) {
            if (on) { requireReady(ctx.org(), c); c.setNextPollAt(Instant.now()); }
            c.setEnabled(on);
        } else if (c.isEnabled() && !"NONE".equals(c.getProvider())) requireReady(ctx.org(), c);   // an edit can't leave a running connection half-configured
        if ("NONE".equals(c.getProvider())) c.setEnabled(false);
        c.setUpdatedBy(ctx.email()); store.mongo().save(c);
        return view(ctx.org());
    }

    private void requireReady(String org, Conn c) {
        if (admin.config(org).getMailboxAddress() == null) throw CrmException.invalid("Enter the support mailbox address in the support settings first.");
        if ("NONE".equals(c.getProvider())) throw CrmException.invalid("Choose a provider first.");
        if ("IMAP".equals(c.getProvider())) {
            if (c.getHost() == null || c.getUsername() == null || c.getPasswordEnc() == null) throw CrmException.invalid("IMAP needs the server, user name and password.");
            if (!providers.containsKey("IMAP")) throw CrmException.invalid("IMAP isn't available on this server.");
            publicOnly(c.getHost());
        }
    }

    private MailboxProvider.Conn open(Conn c) {
        String pw = crypto.decrypt(c.getPasswordEnc());
        return new MailboxProvider.Conn(c.getHost(), c.getPort(), c.getSecurity(), c.getUsername(), pw, c.getFolder());
    }

    /** Opens the connection and counts waiting mail, changing nothing. */
    public Map<String, Object> test(CrmContext.Ctx ctx) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can test the mailbox connection.");
        Conn c = conn(ctx.org());
        if (!"IMAP".equals(c.getProvider())) throw CrmException.invalid("Only the IMAP provider has a connection to test.");
        if (c.getHost() == null || c.getUsername() == null || c.getPasswordEnc() == null) throw CrmException.invalid("IMAP needs the server, user name and password.");
        publicOnly(c.getHost());
        try { int n = providers.get("IMAP").test(open(c)); return Map.of("ok", true, "waiting", n); }
        catch (IOException e) { return Map.of("ok", false, "error", safe(e)); }
    }

    private static String safe(IOException e) { String m = e.getMessage() == null ? "The mailbox could not be read." : e.getMessage(); return m.length() > 200 ? m.substring(0, 200) : m; }

    /** Reads waiting mail now (admin button), then the same path the schedule uses. */
    public Map<String, Object> pollNow(CrmContext.Ctx ctx) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can read the mailbox.");
        Conn c = conn(ctx.org());
        if (!c.isEnabled() || !"IMAP".equals(c.getProvider())) throw CrmException.invalid("Turn the IMAP connection on first.");
        return poll(c);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 90_000)
    public void pollDue() {
        try {
            List<Conn> due = store.mongo().find(Query.query(Criteria.where("enabled").is(true).and("provider").is("IMAP").orOperator(Criteria.where("nextPollAt").is(null), Criteria.where("nextPollAt").lte(Instant.now()))).limit(50), Conn.class);
            for (Conn c : due) {
                // claim the slot first so two instances don't read the same mailbox at once
                var r = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getId()).orOperator(Criteria.where("nextPollAt").is(null), Criteria.where("nextPollAt").lte(Instant.now()))), new Update().set("nextPollAt", Instant.now().plusSeconds(Math.max(MIN_MINUTES, c.getIntervalMinutes()) * 60L)), Conn.class);
                if (r.getModifiedCount() == 0) continue;
                try { poll(c); } catch (RuntimeException e) { log.warn("Mailbox poll failed for a workspace: {}", e.getClass().getSimpleName()); }
            }
        } catch (RuntimeException e) { log.warn("Mailbox scheduler error: {}", e.getClass().getSimpleName()); }
    }

    Map<String, Object> poll(Conn c) {
        Config cfg = admin.config(c.getId());
        Map<String, Object> out = new LinkedHashMap<>(); int read = 0, tickets = 0, replies = 0, ignored = 0, skipped = 0, deferred = 0;
        c.setLastPollAt(Instant.now());
        try {
            if (cfg.getMailboxAddress() == null) throw new IOException("No support mailbox address is set.");
            publicOnly(c.getHost());
            MailboxProvider.Batch batch = providers.get(c.getProvider()).fetch(open(c), BATCH);
            try (batch) {
                for (MailboxProvider.Item it : batch.items()) {
                    read++;
                    if (it.mail() == null) { skipped++; try { it.done(); } catch (IOException ignoredEx) { /* stays unread; skipped again next time */ } continue; }
                    try {
                        Map<String, Object> r = inbound.intake(cfg, it.mail());
                        String res = s(r.get("result"));
                        if ("TICKET_CREATED".equals(res)) tickets++; else if ("REPLY_ADDED".equals(res)) replies++; else ignored++;
                        it.done();
                    } catch (CrmException e) {
                        // a message the intake refuses by its rules (not addressed to the mailbox, no message id, too many from one sender) will never succeed: mark it read
                        if (e.getStatus().is4xxClientError()) { skipped++; try { it.done(); } catch (IOException ignoredEx) { } } else deferred++;
                    } catch (RuntimeException e) { deferred++; }   // left unread: tried again at the next check
                }
                out.put("waiting", batch.waiting());
            }
            c.setLastError(null); c.setFailures(0); c.setLastSuccessAt(Instant.now());
            c.setLastResult(read + " read: " + tickets + " new tickets, " + replies + " replies, " + ignored + " ignored, " + skipped + " skipped, " + deferred + " to retry");
        } catch (IOException | RuntimeException e) {
            c.setFailures(c.getFailures() + 1); c.setLastError(e instanceof IOException io ? safe(io) : (e instanceof CrmException ce ? ce.getMessage() : "The mailbox check failed."));
            c.setLastResult("failed");
            // back off, and stop after repeated failures so a wrong password isn't tried all day (locking the real account)
            if (c.getFailures() >= 5) { c.setEnabled(false); c.setLastError(c.getLastError() + " Switched off after 5 failed checks; fix the settings and turn it on again."); }
            else c.setNextPollAt(Instant.now().plusSeconds(60L * Math.min(60, c.getIntervalMinutes() * (1L << Math.min(4, c.getFailures())))));
        }
        c.setLastRead(read); c.setTotalRead(c.getTotalRead() + read); c.setTotalTickets(c.getTotalTickets() + tickets); c.setTotalReplies(c.getTotalReplies() + replies);
        // only the result fields are written, so the slot claimed by the schedule isn't overwritten with an old value
        Update u = new Update().set("lastPollAt", c.getLastPollAt()).set("lastSuccessAt", c.getLastSuccessAt()).set("lastResult", c.getLastResult()).set("lastError", c.getLastError()).set("lastRead", read)
            .set("failures", c.getFailures()).set("enabled", c.isEnabled()).set("totalRead", c.getTotalRead()).set("totalTickets", c.getTotalTickets()).set("totalReplies", c.getTotalReplies());
        if (c.getLastError() != null) u.set("nextPollAt", c.getNextPollAt());
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getId())), u, Conn.class);
        out.put("read", read); out.put("tickets", tickets); out.put("replies", replies); out.put("ignored", ignored); out.put("skipped", skipped); out.put("retry", deferred);
        out.put("ok", c.getLastError() == null); if (c.getLastError() != null) out.put("error", c.getLastError());
        return out;
    }
}
