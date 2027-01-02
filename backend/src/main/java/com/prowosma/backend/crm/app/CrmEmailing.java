package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import lombok.Data;
import org.springframework.data.domain.Sort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.*;

/**
 * Messages to people on marketing lists: designed e-mail templates, sends with an optional A/B test, open and click tracking, daily limits, and bounce handling.
 * Only people who gave consent and are not unsubscribed or suppressed are ever mailed, checked again at the moment of sending. A send starts only when a person
 * confirms the exact number of recipients. SMS and WhatsApp go through record-only adapters until a provider is connected; nothing is sent by them.
 */
@Service
public class CrmEmailing {
    private static final Logger log = LoggerFactory.getLogger(CrmEmailing.class);
    static final int MAX_RECIPIENTS = 5000, TICK = 50, MAX_TEMPLATES = 200, DEFAULT_DAILY = 200, MAX_DAILY = 5000, FAIL_STOP = 3, PER_PERSON_HOURS = 24;

    @Data @Document("crm_email_settings")
    public static class Settings { @Id private String id; private String postalAddress; private int dailyCap = DEFAULT_DAILY; }

    @Data @Document("crm_email_soft")
    public static class Soft { @Id private String id; private String organizationId; private String email; private List<Instant> at = new ArrayList<>(); }

    private final CrmStore store; private final CrmAudit audit; private final CrmMarketingPlus marketing; private final List<MessageChannel> channels;
    @Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;
    /** Where open and click links point. Unset means tracking is off and links go straight to their address. */
    @Value("${app.public-api-url:}") private String publicApi;

    public CrmEmailing(CrmStore store, CrmAudit audit, CrmMarketingPlus marketing, List<MessageChannel> channels) { this.store = store; this.audit = audit; this.marketing = marketing; this.channels = channels; }

    private static String s(Object o) { return EmailRender.s(o); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    private MessageChannel channel(String id) { for (MessageChannel c : channels) if (c.id().equals(id)) return c; throw CrmException.invalid("Channel must be EMAIL, SMS or WHATSAPP."); }
    boolean tracking() { return publicApi != null && !publicApi.isBlank(); }

    // ── settings ─────────────────────────────────────────────────────────────
    public Settings settings(String org) { Settings x = store.mongo().findById(org, Settings.class); if (x == null) { x = new Settings(); x.setId(org); } return x; }

    public Map<String, Object> channelsView(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        Settings st = settings(ctx.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("postalAddress", st.getPostalAddress()); m.put("dailyCap", st.getDailyCap()); m.put("sentToday", sentToday(ctx.org())); m.put("tracking", tracking());
        List<Map<String, Object>> ch = new ArrayList<>();
        for (MessageChannel c : channels) ch.add(Map.of("id", c.id(), "live", c.live(ctx.org()), "note", c.live(ctx.org()) ? ("WHATSAPP".equals(c.id()) ? "Delivers through your connected WhatsApp Cloud API number (approved template messages only)." : "Delivers through the workspace's mail setup.") : "No provider connected: messages are recorded, nothing is sent."));
        ch.add(Map.of("id", "SOCIAL", "live", false, "note", "Not connected. Posting to social networks needs accounts you authorise; nothing is built for it yet."));
        m.put("channels", ch);
        return m;
    }

    public Map<String, Object> saveSettings(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change the sender details and limits.");
        Settings st = settings(ctx.org());
        if (b.containsKey("postalAddress")) { String a = s(b.get("postalAddress")); if (a.length() > 300) throw CrmException.invalid("The postal address is at most 300 characters."); st.setPostalAddress(a.isEmpty() ? null : a); }
        if (b.get("dailyCap") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > MAX_DAILY) throw CrmException.invalid("The daily limit is 1 to " + MAX_DAILY + "."); st.setDailyCap(n.intValue()); }
        store.mongo().save(st);
        audit.record(ctx, "UPDATE", "EMAIL_SETTINGS", ctx.org(), Map.of("dailyCap", Arrays.asList(null, st.getDailyCap())), null);
        return channelsView(ctx);
    }

    long sentToday(String org) {
        return store.mongo().count(Query.query(org(org).and("status").in("SENT", "RECORDED").and("sentAt").gte(Instant.now().truncatedTo(ChronoUnit.DAYS))), CrmEmailRecipient.class);
    }

    // ── templates ────────────────────────────────────────────────────────────
    public List<CrmEmailTemplate> templates(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        return store.mongo().find(Query.query(org(ctx.org())).with(Sort.by("name")).limit(MAX_TEMPLATES), CrmEmailTemplate.class);
    }

    /** When the template was last edited, or null if it doesn't exist. No rights check: used by approved AI actions, where the approvers are the check. */
    public String templateVersion(String org, String id) {
        CrmEmailTemplate t = store.mongo().findOne(Query.query(org(org).and("_id").is(id)), CrmEmailTemplate.class);
        return t == null ? null : String.valueOf(t.getUpdatedAt());
    }

    public CrmEmailTemplate template(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        CrmEmailTemplate t = store.mongo().findOne(Query.query(org(ctx.org()).and("_id").is(id)), CrmEmailTemplate.class);
        if (t == null) throw CrmException.notFound("template");
        return t;
    }

    public CrmEmailTemplate saveTemplate(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailTemplate t;
        if (id == null) {
            if (store.mongo().count(Query.query(org(ctx.org())), CrmEmailTemplate.class) >= MAX_TEMPLATES) throw CrmException.invalid("At most " + MAX_TEMPLATES + " templates.");
            t = new CrmEmailTemplate(); t.setId(id()); t.setOrganizationId(ctx.org());
        } else t = template(ctx, id);
        if (id == null || b.containsKey("name")) { String n = s(b.get("name")); if (n.isEmpty() || n.length() > 80) throw CrmException.invalid("Give the template a name of up to 80 characters."); t.setName(n); }
        if (id == null || b.containsKey("subject")) { String x = s(b.get("subject")); if (x.isEmpty() || x.length() > 150) throw CrmException.invalid("The subject is required, up to 150 characters."); EmailRender.fields(x); t.setSubject(x); }
        if (b.containsKey("preheader")) { String x = s(b.get("preheader")); if (x.length() > 150) throw CrmException.invalid("The preview text is at most 150 characters."); EmailRender.fields(x); t.setPreheader(x.isEmpty() ? null : x); }
        if (id == null || b.containsKey("blocks")) t.setBlocks(EmailRender.clean(b.get("blocks")));
        t.setUpdatedBy(ctx.email()); t.setUpdatedAt(Instant.now());
        try { store.mongo().save(t); } catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE_NAME", "There is already a template with that name."); }
        audit.record(ctx, id == null ? "CREATE" : "UPDATE", "EMAIL_TEMPLATE", t.getId(), Map.of("name", Arrays.asList(null, t.getName())), null);
        return t;
    }

    public void deleteTemplate(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.DELETE);
        template(ctx, id);
        if (store.mongo().exists(Query.query(org(ctx.org()).and("status").in("DRAFT", "TESTING", "SENDING", "PAUSED").and("variants.templateId").is(id)), CrmEmailSend.class)) throw CrmException.conflict("IN_USE", "A send that hasn't finished uses this template.");
        store.mongo().remove(Query.query(org(ctx.org()).and("_id").is(id)), CrmEmailTemplate.class);
        audit.record(ctx, "DELETE", "EMAIL_TEMPLATE", id, Map.of(), null);
    }

    private Map<String, String> vars(String name, String email) {
        String n = s(name); String[] p = n.split("\\s+", 2);
        Map<String, String> v = new HashMap<>(); v.put("name", n); v.put("firstName", p.length > 0 ? p[0] : ""); v.put("lastName", p.length > 1 ? p[1] : ""); v.put("email", s(email)); return v;
    }

    private String unsubUrl(String org, String email) { return frontendUrl + "/unsubscribe/" + marketing.unsubToken(org, email); }

    private String address(String org) { String a = settings(org).getPostalAddress(); if (a == null) throw CrmException.conflict("NO_ADDRESS", "Enter the sender's postal address in the sending settings first. It is printed in every e-mail."); return a; }

    /** A preview with sample values; the unsubscribe and tracking links are shown as they will look but lead nowhere. */
    public Map<String, Object> preview(CrmContext.Ctx ctx, String id) {
        CrmEmailTemplate t = template(ctx, id); Map<String, String> v = vars("Asha Rao", "asha@example.com");
        String a = settings(ctx.org()).getPostalAddress();
        String html = EmailRender.html(t.getBlocks(), t.getPreheader(), v, a == null ? "(your postal address will be printed here)" : a, frontendUrl + "/unsubscribe/preview", null, (i, u) -> u);
        return Map.of("subject", EmailRender.subject(t.getSubject(), v), "html", html);
    }

    /** Sends the template to the signed-in person's own address only. */
    public Map<String, Object> testSend(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailTemplate t = template(ctx, id); Map<String, String> v = vars("Test Person", ctx.email());
        String html = EmailRender.html(t.getBlocks(), t.getPreheader(), v, address(ctx.org()), frontendUrl + "/unsubscribe/test", null, (i, u) -> u);
        boolean ok = channel("EMAIL").send(ctx.email(), ctx.email(), "[Test] " + EmailRender.subject(t.getSubject(), v), html);
        if (!ok) throw CrmException.conflict("MAIL_FAILED", "The mail server didn't accept the test e-mail. Check the workspace mail settings.");
        return Map.of("sentTo", ctx.email());
    }

    // ── sends ────────────────────────────────────────────────────────────────
    public List<CrmEmailSend> sends(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        return store.mongo().find(Query.query(org(ctx.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), CrmEmailSend.class);
    }

    public CrmEmailSend send(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        CrmEmailSend x = store.mongo().findOne(Query.query(org(ctx.org()).and("_id").is(id)), CrmEmailSend.class);
        if (x == null) throw CrmException.notFound("send");
        return x;
    }

    @SuppressWarnings("unchecked")
    public CrmEmailSend saveSend(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailSend x;
        if (id == null) { x = new CrmEmailSend(); x.setId(id()); x.setOrganizationId(ctx.org()); x.setCreatedBy(ctx.email()); x.setCreatedAt(Instant.now()); }
        else { x = send(ctx, id); if (!"DRAFT".equals(x.getStatus())) throw CrmException.conflict("NOT_DRAFT", "Only a draft can be changed."); }
        if (id == null || b.containsKey("name")) { String n = s(b.get("name")); if (n.isEmpty() || n.length() > 80) throw CrmException.invalid("Give the send a name of up to 80 characters."); x.setName(n); }
        if (b.containsKey("channel")) x.setChannel(channel(s(b.get("channel")).toUpperCase(Locale.ROOT)).id());
        if (id == null || b.containsKey("listId")) { String l = s(b.get("listId")); if (l.isEmpty()) throw CrmException.invalid("Choose the list to send to."); x.setListKind(marketing.listKind(ctx, l)); x.setListId(l); }
        if (id == null || b.containsKey("variants")) {
            if (!(b.get("variants") instanceof List<?> in) || in.isEmpty() || in.size() > 3) throw CrmException.invalid("Give one message, or two or three variants for an A/B test.");
            List<CrmEmailSend.Variant> vs = new ArrayList<>(); String keys = "ABC";
            for (Object o : in) {
                Map<String, Object> m = (Map<String, Object>) o; CrmEmailSend.Variant v = new CrmEmailSend.Variant(); v.setKey(String.valueOf(keys.charAt(vs.size())));
                if ("EMAIL".equals(x.getChannel())) { v.setTemplateId(s(m.get("templateId"))); template(ctx, v.getTemplateId()); String sub = s(m.get("subject")); if (sub.length() > 150) throw CrmException.invalid("The subject is at most 150 characters."); EmailRender.fields(sub); v.setSubject(sub.isEmpty() ? null : sub); }
                else { String body = s(m.get("body")); if (body.isEmpty() || body.length() > 600) throw CrmException.invalid("The message text is required, up to 600 characters."); EmailRender.fields(body); v.setBody(body); }
                vs.add(v);
            }
            x.setVariants(vs); x.setAbTest(vs.size() > 1);
        }
        if (b.get("testPercent") instanceof Number n) { if (n.intValue() < 10 || n.intValue() > 50) throw CrmException.invalid("The test group is 10 to 50 percent of the list."); x.setTestPercent(n.intValue()); }
        if (b.get("waitHours") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > 72) throw CrmException.invalid("Wait 1 to 72 hours before picking the winner."); x.setWaitHours(n.intValue()); }
        if (b.containsKey("metric")) { String m = s(b.get("metric")).toUpperCase(Locale.ROOT); if (!Set.of("OPEN", "CLICK").contains(m)) throw CrmException.invalid("The winner is decided by OPEN or CLICK."); x.setMetric(m); }
        if (x.isAbTest() && !"EMAIL".equals(x.getChannel())) throw CrmException.invalid("A/B tests are for e-mail only.");
        store.mongo().save(x);
        audit.record(ctx, id == null ? "CREATE" : "UPDATE", "EMAIL_SEND", x.getId(), Map.of("name", Arrays.asList(null, x.getName())), null);
        return x;
    }

    public void deleteSend(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.DELETE);
        CrmEmailSend x = send(ctx, id);
        if (!"DRAFT".equals(x.getStatus())) throw CrmException.conflict("NOT_DRAFT", "Only a draft can be deleted. Cancel a running send instead.");
        store.mongo().remove(Query.query(org(ctx.org()).and("_id").is(id)), CrmEmailSend.class);
    }

    /** What would go out now: how many people may be mailed, and what the limits allow. */
    public Map<String, Object> audience(CrmContext.Ctx ctx, String id) {
        CrmEmailSend x = send(ctx, id); int[] left = {0};
        List<CrmMarketingPlus.Mailable> ok = mailable(ctx, x, left);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("canMail", ok.size()); m.put("leftOut", left[0]); m.put("dailyCap", settings(ctx.org()).getDailyCap()); m.put("sentToday", sentToday(ctx.org())); m.put("cappedAt", MAX_RECIPIENTS);
        return m;
    }

    private List<CrmMarketingPlus.Mailable> mailable(CrmContext.Ctx ctx, CrmEmailSend x, int[] left) {
        List<CrmMarketingPlus.Mailable> all = marketing.mailable(ctx, x.getListId(), MAX_RECIPIENTS, left);
        if ("EMAIL".equals(x.getChannel())) return all;
        List<CrmMarketingPlus.Mailable> withPhone = new ArrayList<>();
        for (CrmMarketingPlus.Mailable m : all) if (m.phone() != null && !m.phone().isBlank()) withPhone.add(m); else left[0]++;
        return withPhone;
    }

    /** Starts the send. {@code confirmCount} must equal the number of people who would be mailed right now, so nobody sends to a list they haven't looked at. */
    public CrmEmailSend start(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailSend x = send(ctx, id);
        if (!"DRAFT".equals(x.getStatus())) throw CrmException.conflict("NOT_DRAFT", "This send has already been started.");
        if ("EMAIL".equals(x.getChannel())) address(ctx.org());
        int[] left = {0}; List<CrmMarketingPlus.Mailable> ok = mailable(ctx, x, left);
        if (ok.isEmpty()) throw CrmException.conflict("NOBODY", "Nobody on this list can be mailed right now.");
        if (!(b.get("confirmCount") instanceof Number n) || n.intValue() != ok.size()) throw CrmException.conflict("CONFIRM_COUNT", "Confirm the number of people this goes to (" + ok.size() + "). The list may have changed since you looked.");
        if (ok.size() > settings(ctx.org()).getDailyCap() * 10L) throw CrmException.conflict("TOO_BIG", "That is more than ten days of the daily limit. Raise the limit or choose a smaller list.");
        for (CrmEmailSend.Variant v : x.getVariants()) if (v.getTemplateId() != null) { CrmEmailTemplate t = template(ctx, v.getTemplateId()); v.setBlocks(t.getBlocks()); v.setPreheader(t.getPreheader()); if (v.getSubject() == null) v.setSubject(t.getSubject()); }
        List<CrmEmailSend.Variant> vs = x.getVariants(); List<CrmMarketingPlus.Mailable> shuffled = new ArrayList<>(ok); Collections.shuffle(shuffled);
        int testN = x.isAbTest() ? Math.max(vs.size(), ok.size() * x.getTestPercent() / 100) : 0; int queued = 0;
        for (int i = 0; i < shuffled.size(); i++) {
            CrmMarketingPlus.Mailable m = shuffled.get(i); CrmEmailRecipient r = new CrmEmailRecipient();
            r.setId(id()); r.setOrganizationId(ctx.org()); r.setSendId(x.getId()); r.setChannel(x.getChannel()); r.setRecordType(m.kind()); r.setRecordId(m.id()); r.setName(m.name()); r.setEmail(m.email()); r.setPhone(m.phone());
            if (!x.isAbTest()) r.setVariant("A"); else if (i < testN) { r.setVariant(vs.get(i % vs.size()).getKey()); r.setInTest(true); } else r.setVariant("REST");
            try { store.mongo().insert(r); queued++; } catch (org.springframework.dao.DuplicateKeyException ignored) { /* already queued */ }
        }
        x.setQueued(queued); x.setStatus(x.isAbTest() ? "TESTING" : "SENDING"); x.setStartedBy(ctx.email()); x.setStartedAt(Instant.now());
        store.mongo().save(x);
        audit.record(ctx, "START", "EMAIL_SEND", x.getId(), Map.of("recipients", Arrays.asList(null, queued)), null);
        return x;
    }

    public CrmEmailSend pause(CrmContext.Ctx ctx, String id, boolean pause) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailSend x = send(ctx, id);
        if (pause) { if (!Set.of("TESTING", "SENDING").contains(x.getStatus())) throw CrmException.conflict("NOT_RUNNING", "Only a running send can be paused."); x.setStatus("PAUSED"); x.setPausedReason("Paused by " + ctx.email()); }
        else { if (!"PAUSED".equals(x.getStatus())) throw CrmException.conflict("NOT_PAUSED", "This send isn't paused."); x.setStatus(x.isAbTest() && x.getWinner() == null ? "TESTING" : "SENDING"); x.setPausedReason(null); }
        store.mongo().save(x); audit.record(ctx, pause ? "PAUSE" : "RESUME", "EMAIL_SEND", id, Map.of(), null); return x;
    }

    public CrmEmailSend cancel(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmEmailSend x = send(ctx, id);
        if (Set.of("DONE", "CANCELLED").contains(x.getStatus())) throw CrmException.conflict("FINISHED", "This send is already finished.");
        store.mongo().updateMulti(Query.query(org(ctx.org()).and("sendId").is(id).and("status").is("QUEUED")), new Update().set("status", "SKIPPED").set("error", "Send cancelled"), CrmEmailRecipient.class);
        x.setStatus("CANCELLED"); x.setFinishedAt(Instant.now()); recount(x); store.mongo().save(x);
        audit.record(ctx, "CANCEL", "EMAIL_SEND", id, Map.of(), null); return x;
    }

    public List<CrmEmailRecipient> recipients(CrmContext.Ctx ctx, String id, String status, int limit) {
        send(ctx, id);
        Criteria c = org(ctx.org()).and("sendId").is(id); if (status != null && !status.isBlank()) c = c.and("status").is(status.toUpperCase(Locale.ROOT));
        return store.mongo().find(Query.query(c).limit(Math.max(1, Math.min(limit, 500))), CrmEmailRecipient.class);
    }

    /** Per-variant results: sent, opened, clicked, bounced, with rates. */
    public Map<String, Object> results(CrmContext.Ctx ctx, String id) {
        CrmEmailSend x = send(ctx, id); recount(x);
        List<Map<String, Object>> vs = new ArrayList<>();
        for (CrmEmailSend.Variant v : x.getVariants()) vs.add(variantStats(ctx.org(), x.getId(), v.getKey()));
        Map<String, Object> m = new LinkedHashMap<>(); m.put("send", x); m.put("variants", vs); m.put("tracking", tracking());
        m.put("note", tracking() ? "Opens are counted from a tiny image and are unreliable: many mail programs load it automatically or block it. Clicks are more trustworthy." : "Open and click tracking is off (no public address is set on the server), so opens and clicks stay at zero and an A/B winner can't be chosen by them.");
        return m;
    }

    private Map<String, Object> variantStats(String org, String sendId, String key) {
        Criteria base = org(org).and("sendId").is(sendId).and("variant").is(key);
        long sent = store.mongo().count(Query.query(base).addCriteria(Criteria.where("status").in("SENT", "RECORDED")), CrmEmailRecipient.class);
        long opened = store.mongo().count(Query.query(org(org).and("sendId").is(sendId).and("variant").is(key).and("openedAt").ne(null)), CrmEmailRecipient.class);
        long clicked = store.mongo().count(Query.query(org(org).and("sendId").is(sendId).and("variant").is(key).and("clicks").gt(0)), CrmEmailRecipient.class);
        long bounced = store.mongo().count(Query.query(org(org).and("sendId").is(sendId).and("variant").is(key).and("bounce").ne(null)), CrmEmailRecipient.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("variant", key); m.put("sent", sent); m.put("opened", opened); m.put("clicked", clicked); m.put("bounced", bounced);
        m.put("openRate", sent == 0 ? 0 : Math.round(1000.0 * opened / sent) / 10.0); m.put("clickRate", sent == 0 ? 0 : Math.round(1000.0 * clicked / sent) / 10.0);
        return m;
    }

    private void recount(CrmEmailSend x) {
        Criteria b = org(x.getOrganizationId()).and("sendId").is(x.getId());
        x.setSent((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("status").in("SENT", "RECORDED")), CrmEmailRecipient.class));
        x.setFailed((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("status").is("FAILED")), CrmEmailRecipient.class));
        x.setSkipped((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("status").is("SKIPPED")), CrmEmailRecipient.class));
        x.setOpens((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("openedAt").ne(null)), CrmEmailRecipient.class));
        x.setClicks((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("clicks").gt(0)), CrmEmailRecipient.class));
        x.setBounces((int) store.mongo().count(Query.query(org(x.getOrganizationId()).and("sendId").is(x.getId()).and("bounce").ne(null)), CrmEmailRecipient.class));
    }

    // ── the sender ───────────────────────────────────────────────────────────
    @Scheduled(fixedDelay = 60_000, initialDelay = 120_000)
    public void tickAll() {
        try {
            for (String o : store.mongo().findDistinct(Query.query(Criteria.where("status").in("TESTING", "SENDING")), "organizationId", CrmEmailSend.class, String.class)) {
                try { tick(o, Instant.now()); } catch (RuntimeException e) { log.warn("E-mail sending failed for a workspace: {}", e.getClass().getSimpleName()); }
            }
        } catch (RuntimeException e) { log.warn("E-mail sender error: {}", e.getClass().getSimpleName()); }
    }

    /** One pass for a workspace: up to {@value #TICK} messages, never past the daily limit. Returns how many were handled. */
    int tick(String orgId, Instant now) {
        int handled = 0;
        for (CrmEmailSend x : store.mongo().find(Query.query(org(orgId).and("status").in("TESTING", "SENDING")), CrmEmailSend.class)) {
            // claim so two servers don't both send this batch
            Instant claim = now.minusSeconds(20);
            var got = store.mongo().findAndModify(Query.query(Criteria.where("_id").is(x.getId()).orOperator(Criteria.where("claimedAt").is(null), Criteria.where("claimedAt").lt(claim))), new Update().set("claimedAt", now), FindAndModifyOptions.options().returnNew(true), org.bson.Document.class, "crm_email_sends");
            if (got == null) continue;
            x = store.mongo().findById(x.getId(), CrmEmailSend.class); if (x == null) continue;
            handled += run(x, now);
        }
        return handled;
    }

    private int run(CrmEmailSend x, Instant now) {
        String org = x.getOrganizationId(); int handled = 0, consecutiveFails = 0;
        long room = settings(org).getDailyCap() - sentToday(org);
        Criteria c = org(org).and("sendId").is(x.getId()).and("status").is("QUEUED");
        if ("TESTING".equals(x.getStatus())) c = c.and("inTest").is(true); else c = c.and("variant").ne("REST");
        if (room > 0) for (CrmEmailRecipient r : store.mongo().find(Query.query(c).limit((int) Math.min(TICK, room)), CrmEmailRecipient.class)) {
            handled++; String outcome = deliver(x, r);
            if ("FAILED".equals(outcome)) { if (++consecutiveFails >= FAIL_STOP) { x.setStatus("PAUSED"); x.setPausedReason("Paused: " + FAIL_STOP + " messages in a row were refused. Check the mail settings, then resume."); break; } } else consecutiveFails = 0;
        }
        advance(x, now, room <= 0);
        recount(x); store.mongo().save(x);
        return handled;
    }

    /** Moves the send on: finishes the A/B test and picks the winner, or marks the send done. */
    private void advance(CrmEmailSend x, Instant now, boolean capped) {
        if ("PAUSED".equals(x.getStatus())) return;
        String org = x.getOrganizationId();
        long testLeft = store.mongo().count(Query.query(org(org).and("sendId").is(x.getId()).and("status").is("QUEUED").and("inTest").is(true)), CrmEmailRecipient.class);
        if ("TESTING".equals(x.getStatus()) && testLeft == 0) {
            if (x.getTestEndsAt() == null) x.setTestEndsAt(now.plus(x.getWaitHours(), ChronoUnit.HOURS));
            if (!now.isBefore(x.getTestEndsAt())) {
                String win = x.getVariants().get(0).getKey(); double best = -1;
                for (CrmEmailSend.Variant v : x.getVariants()) { Map<String, Object> st = variantStats(org, x.getId(), v.getKey()); double rate = ((Number) st.get("OPEN".equals(x.getMetric()) ? "openRate" : "clickRate")).doubleValue(); if (rate > best) { best = rate; win = v.getKey(); } }
                x.setWinner(win);   // a tie, or no tracking data at all, keeps the first variant
                store.mongo().updateMulti(Query.query(org(org).and("sendId").is(x.getId()).and("variant").is("REST")), new Update().set("variant", win), CrmEmailRecipient.class);
                x.setStatus("SENDING");
            }
            return;
        }
        if ("SENDING".equals(x.getStatus()) && !capped) {
            long left = store.mongo().count(Query.query(org(org).and("sendId").is(x.getId()).and("status").is("QUEUED")), CrmEmailRecipient.class);
            if (left == 0) { x.setStatus("DONE"); x.setFinishedAt(now); }
        }
    }

    /** Sends one queued message after checking consent again. Returns SENT, RECORDED, SKIPPED or FAILED. */
    private String deliver(CrmEmailSend x, CrmEmailRecipient r) {
        String org = x.getOrganizationId();
        CrmMarketingPlus.Mailable m = marketing.mailableRecord(org, r.getRecordType(), r.getRecordId());
        if (m == null || !m.email().equals(r.getEmail())) return mark(r, "SKIPPED", "No longer eligible (consent withdrawn, unsubscribed, suppressed or changed)");
        CrmEmailSend.Variant v = x.getVariants().stream().filter(y -> y.getKey().equals(r.getVariant())).findFirst().orElse(x.getVariants().get(0));
        Map<String, String> vars = vars(r.getName(), r.getEmail());
        try {
            MessageChannel ch = channel(r.getChannel());
            boolean ok;
            if ("EMAIL".equals(r.getChannel())) {
                String html = EmailRender.html(v.getBlocks(), v.getPreheader(), vars, address(org), unsubUrl(org, r.getEmail()), tracking() ? publicApi + "/api/public/crm/t/" + r.getId() + "/o.gif" : null, (i, u) -> tracking() && !x.getId().startsWith("journey:") ? publicApi + "/api/public/crm/t/" + r.getId() + "/c/" + i : u);
                ok = ch.send(r.getEmail(), r.getName(), EmailRender.subject(v.getSubject(), vars), html);
            } else ok = ch.send(org, r.getPhone(), r.getName(), null, EmailRender.merge(v.getBody(), vars));
            if (!ok) return mark(r, "FAILED", "The mail server refused it");
            return mark(r, ch.live(org) ? "SENT" : "RECORDED", null);
        } catch (RuntimeException e) { return mark(r, "FAILED", e instanceof CrmException ? e.getMessage() : "Could not be sent"); }
    }

    private String mark(CrmEmailRecipient r, String status, String error) {
        r.setStatus(status); r.setError(error); if ("SENT".equals(status) || "RECORDED".equals(status)) r.setSentAt(Instant.now());
        store.mongo().save(r); return status;
    }

    /**
     * One message to one person from a journey step. Refused (returned as a reason) when they may not be mailed, when they already got marketing mail in the last
     * day, when the daily limit is used up, or when no postal address is set. Never throws for those: the journey records the reason and moves on.
     */
    public String sendToRecord(CrmContext.Ctx ctx, String templateId, String kind, String recordId, String source) {
        CrmEmailTemplate t = store.mongo().findOne(Query.query(org(ctx.org()).and("_id").is(templateId)), CrmEmailTemplate.class);
        if (t == null) return "skipped: the template no longer exists";
        if (settings(ctx.org()).getPostalAddress() == null) return "skipped: no sender postal address is set";
        CrmMarketingPlus.Mailable m = marketing.mailableRecord(ctx.org(), kind, recordId);
        if (m == null) return "skipped: this person may not be mailed";
        if (store.mongo().exists(Query.query(org(ctx.org()).and("email").is(m.email()).and("status").is("SENT").and("sentAt").gte(Instant.now().minus(PER_PERSON_HOURS, ChronoUnit.HOURS))), CrmEmailRecipient.class)) return "skipped: they already received a marketing e-mail in the last " + PER_PERSON_HOURS + " hours";
        if (sentToday(ctx.org()) >= settings(ctx.org()).getDailyCap()) return "skipped: the daily sending limit is used up";
        CrmEmailRecipient r = new CrmEmailRecipient(); r.setId(id()); r.setOrganizationId(ctx.org()); r.setSendId(source); r.setRecordType(kind); r.setRecordId(recordId); r.setName(m.name()); r.setEmail(m.email()); r.setVariant("A");
        try { store.mongo().insert(r); } catch (org.springframework.dao.DuplicateKeyException e) { return "skipped: already sent from this step"; }
        CrmEmailSend x = new CrmEmailSend(); x.setId(source); x.setOrganizationId(ctx.org());
        CrmEmailSend.Variant v = new CrmEmailSend.Variant(); v.setKey("A"); v.setSubject(t.getSubject()); v.setBlocks(t.getBlocks()); v.setPreheader(t.getPreheader()); x.setVariants(List.of(v));
        String out = deliver(x, r);
        return "SENT".equals(out) ? "e-mailed " + m.email() : out.toLowerCase(Locale.ROOT) + (r.getError() == null ? "" : ": " + r.getError());
    }

    // ── tracking (public; the random recipient id is the credential) ─────────
    public void opened(String rid) {
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(rid).and("openedAt").is(null)), new Update().set("openedAt", Instant.now()), CrmEmailRecipient.class);
    }

    /** Counts the click and returns the address recorded in the send, or null. Only addresses that were in the template can ever be returned. */
    public String clicked(String rid, int index) {
        CrmEmailRecipient r = store.mongo().findById(rid, CrmEmailRecipient.class);
        if (r == null || r.getSendId() == null) return null;
        List<Map<String, Object>> blocks = null;
        if (r.getSendId().startsWith("journey:")) return null;
        CrmEmailSend x = store.mongo().findById(r.getSendId(), CrmEmailSend.class);
        if (x == null) return null;
        for (CrmEmailSend.Variant v : x.getVariants()) if (v.getKey().equals(r.getVariant())) blocks = v.getBlocks();
        if (blocks == null) return null;
        int n = 0;
        for (Map<String, Object> b : blocks) if ("BUTTON".equals(s(b.get("type")))) { if (n++ == index) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(rid)), new Update().inc("clicks", 1).set("openedAt", r.getOpenedAt() == null ? Instant.now() : r.getOpenedAt()), CrmEmailRecipient.class);
            return s(b.get("url"));
        } }
        return null;
    }

    // ── bounces ──────────────────────────────────────────────────────────────
    /**
     * Records that a message to this address could not be delivered (or was reported as spam). Only addresses this workspace actually mailed are accepted, so a
     * forged report can't silence an unrelated address. HARD and COMPLAINT suppress at once; three SOFT in 30 days suppress too.
     */
    public Map<String, Object> recordBounce(String org, String email, String kind, String reason, String source) {
        String e = s(email).toLowerCase(Locale.ROOT);
        if (!Set.of("HARD", "SOFT", "COMPLAINT").contains(kind)) throw CrmException.invalid("Kind is HARD, SOFT or COMPLAINT.");
        CrmEmailRecipient last = store.mongo().findOne(Query.query(org(org).and("email").is(e).and("status").is("SENT")).with(Sort.by(Sort.Direction.DESC, "sentAt")), CrmEmailRecipient.class);
        if (last == null) throw CrmException.notFound("a message we sent to that address");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(last.getId())), new Update().set("bounce", kind).set("error", s(reason).length() > 200 ? s(reason).substring(0, 200) : s(reason)), CrmEmailRecipient.class);
        boolean suppressed = false;
        if (!"SOFT".equals(kind)) { marketing.suppressFrom(org, e, "COMPLAINT".equals(kind) ? "COMPLAINT" : "BOUNCE", source); suppressed = true; }
        else {
            Soft sf = store.mongo().findById(org + ":" + e, Soft.class); if (sf == null) { sf = new Soft(); sf.setId(org + ":" + e); sf.setOrganizationId(org); sf.setEmail(e); }
            Instant cut = Instant.now().minus(30, ChronoUnit.DAYS); sf.getAt().removeIf(t -> t.isBefore(cut)); sf.getAt().add(Instant.now()); store.mongo().save(sf);
            if (sf.getAt().size() >= 3) { marketing.suppressFrom(org, e, "BOUNCE", source); suppressed = true; }
        }
        return Map.of("recorded", true, "kind", kind, "suppressed", suppressed);
    }

    private static final Pattern FINAL = Pattern.compile("(?i)(?:final|original)-recipient:\\s*rfc822;\\s*<?([^\\s<>;]+@[^\\s<>;]+)>?");
    private static final Pattern ANGLE = Pattern.compile("<([^\\s<>@]+@[^\\s<>]+)>");
    private static final Pattern STATUS = Pattern.compile("(?i)status:\\s*([245])\\.\\d+\\.\\d+");

    /**
     * Recognises a delivery-failure notice arriving in the support mailbox. Returns a result if it was one (and records it), or null for ordinary mail so the
     * caller goes on to make a ticket. Needs a mailer-daemon style sender or a standard failure subject, and a failed address this workspace really mailed.
     */
    public Map<String, Object> handleIncomingBounce(String org, Map<String, Object> mail) {
        String from = s(mail.get("from")).toLowerCase(Locale.ROOT), subj = s(mail.get("subject")).toLowerCase(Locale.ROOT), text = s(mail.get("text"));
        boolean daemon = from.startsWith("mailer-daemon@") || from.startsWith("postmaster@") || from.startsWith("mail-daemon@");
        boolean subject = subj.contains("undelivered mail") || subj.contains("delivery status notification") || subj.contains("mail delivery failed") || subj.contains("returned mail") || subj.contains("failure notice");
        if (!daemon && !(subject && s(mail.get("autoSubmitted")).toLowerCase(Locale.ROOT).startsWith("auto"))) return null;
        Matcher m = FINAL.matcher(text); String addr = m.find() ? m.group(1) : null;
        if (addr == null) { Matcher a = ANGLE.matcher(text); while (a.find()) { String cand = a.group(1).toLowerCase(Locale.ROOT); if (!cand.startsWith("mailer-daemon") && !cand.startsWith("postmaster")) { addr = cand; break; } } }
        if (addr == null) return null;
        Matcher st = STATUS.matcher(text); String cls = st.find() ? st.group(1) : "5";
        String kind = "4".equals(cls) ? "SOFT" : "HARD";
        try { Map<String, Object> r = recordBounce(org, addr, kind, "Delivery failure notice", "bounce-mailbox"); Map<String, Object> out = new LinkedHashMap<>(r); out.put("result", "BOUNCE_RECORDED"); out.put("address", addr); return out; }
        catch (CrmException e) { return null; }   // not an address we mailed: treat as ordinary mail
    }
}
