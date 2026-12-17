package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/**
 * Sends signed JSON events to addresses an admin has registered. The secret is shown once when created (or rotated) and never again.
 * Delivery runs in the background, never delays or fails the person's own save, makes one attempt (no retries), does not follow redirects,
 * and refuses addresses on private networks. Nothing here has been run against a real receiver yet.
 */
@Service
public class CrmWebhooks {
    private static final Logger log = LoggerFactory.getLogger(CrmWebhooks.class);
    public static final Set<String> EVENTS = Set.of("LEAD_CREATED", "DEAL_CREATED", "DEAL_STAGE_CHANGED", "TICKET_CREATED");
    static final Set<String> FIELDS = Set.of("name", "url", "enabled", "events");
    private static final Set<String> SAFE_FACTS = Set.of("name", "displayName", "subject", "status", "stageId", "amount", "currency", "priority", "number", "scoreCategory", "source");
    static final int MAX_HOOKS = 10, DISABLE_AFTER = 10;

    /** Performs one HTTP POST and returns the status code. Replaceable so tests need no network. */
    public interface Sender { int post(String url, Map<String, String> headers, String body) throws Exception; }

    private final CrmStore store;
    private final CrmAudit audit;
    private final ObjectMapper mapper;
    private final Sender sender;
    private final Executor executor;
    private final java.util.function.Predicate<String> publicHost;

    @Autowired
    public CrmWebhooks(CrmStore store, CrmAudit audit, ObjectMapper mapper) {
        this(store, audit, mapper, realSender(), new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(200), new ThreadPoolExecutor.DiscardPolicy()), WebhookSigner::hostIsPublic);
    }

    CrmWebhooks(CrmStore store, CrmAudit audit, ObjectMapper mapper, Sender sender, Executor executor, java.util.function.Predicate<String> publicHost) {
        this.store = store; this.audit = audit; this.mapper = mapper; this.sender = sender; this.executor = executor; this.publicHost = publicHost;
    }

    private static Sender realSender() {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(3)).build();
        return (url, headers, body) -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).POST(HttpRequest.BodyPublishers.ofString(body));
            headers.forEach(b::header);
            return client.send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        };
    }

    // ── administration ───────────────────────────────────────────────────────
    private static Map<String, Object> view(CrmWebhook w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", w.getId()); m.put("name", w.getName()); m.put("url", w.getUrl()); m.put("enabled", w.isEnabled()); m.put("events", w.getEvents());
        m.put("lastDeliveryAt", w.getLastDeliveryAt()); m.put("lastStatus", w.getLastStatus()); m.put("consecutiveFailures", w.getConsecutiveFailures()); m.put("version", w.getVersion());
        return m;
    }

    public List<Map<String, Object>> list(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)).with(Sort.by("createdAt")), CrmWebhook.class).stream().map(CrmWebhooks::view).toList();
    }

    private void check(CrmWebhook w) {
        if (w.getName() == null || w.getName().isBlank()) throw CrmException.invalid("Give the webhook a name.");
        w.setName(w.getName().trim());
        String problem = WebhookSigner.urlProblem(w.getUrl());
        if (problem != null) throw CrmException.invalid(problem);
        w.setUrl(w.getUrl().trim());
        if (w.getEvents() == null || w.getEvents().isEmpty()) throw CrmException.invalid("Choose at least one event.");
        for (String e : w.getEvents()) if (!EVENTS.contains(e)) throw CrmException.invalid("\"" + e + "\" isn't an event you can subscribe to.");
        w.setEvents(new ArrayList<>(new LinkedHashSet<>(w.getEvents())));
    }

    private static String newSecret() { byte[] b = new byte[32]; new SecureRandom().nextBytes(b); return "whsec_" + HexFormat.of().formatHex(b); }

    /** The only response that ever contains the secret. */
    public Map<String, Object> create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmWebhook w = store.create(CrmWebhook.class, body, FIELDS);
        check(w);
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)), CrmWebhook.class) >= MAX_HOOKS) throw CrmException.conflict("TOO_MANY", "A workspace can have " + MAX_HOOKS + " webhooks. Remove one first.");
        String secret = newSecret();
        w.setSecret(secret); w.setEnabled(true);
        CrmWebhook saved = store.insert(w, ctx, CrmObject.SETTINGS);
        audit.record(ctx, "CREATE", "WEBHOOK", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName()), "url", Arrays.asList(null, saved.getUrl())), null);
        Map<String, Object> out = view(saved); out.put("secret", secret); out.put("secretNote", "Copy this now. It won't be shown again.");
        return out;
    }

    public Map<String, Object> update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmWebhook w = store.load(CrmWebhook.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "webhook");
        Map<String, Object> changes = store.patch(w, body, FIELDS);
        check(w);
        if (body.containsKey("enabled") && w.isEnabled()) w.setConsecutiveFailures(0);
        CrmWebhook saved = store.save(w, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "WEBHOOK", id, changes, null);
        return view(saved);
    }

    public Map<String, Object> rotateSecret(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmWebhook w = store.load(CrmWebhook.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "webhook");
        String secret = newSecret();
        w.setSecret(secret);
        CrmWebhook saved = store.save(w, ctx, null);
        audit.record(ctx, "ROTATE_SECRET", "WEBHOOK", id, Map.of(), null);
        Map<String, Object> out = view(saved); out.put("secret", secret); out.put("secretNote", "Copy this now. It won't be shown again. The old secret no longer works.");
        return out;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmWebhook w = store.load(CrmWebhook.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "webhook");
        w.setArchived(true); w.setEnabled(false); w.setArchivedAt(Instant.now());
        store.save(w, ctx, null);
        audit.record(ctx, "ARCHIVE", "WEBHOOK", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    public List<CrmWebhookDelivery> deliveries(CrmContext.Ctx ctx, String webhookId) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        Criteria c = Criteria.where("organizationId").is(ctx.org());
        if (webhookId != null && !webhookId.isBlank()) c = c.and("webhookId").is(webhookId);
        return store.mongo().find(new Query(c).with(Sort.by(Sort.Direction.DESC, "at")).limit(100), CrmWebhookDelivery.class);
    }

    /** Sends a test event so an admin can see the receiver verify the signature. Runs now, not in the background. */
    public CrmWebhookDelivery test(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmWebhook w = store.load(CrmWebhook.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "webhook");
        return deliver(ctx.org(), w, "PING", "webhook", w.getId(), Map.of("message", "Test event from Prowosma CRM"));
    }

    // ── dispatch ─────────────────────────────────────────────────────────────
    /** Called after a lead, deal or ticket was saved. Never throws and never waits for the receiver. */
    public void dispatch(CrmContext.Ctx ctx, String event, String recordType, String recordId, Map<String, Object> facts) {
        try {
            List<CrmWebhook> hooks = store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("enabled").is(true).and("archived").is(false).and("events").is(event)).limit(MAX_HOOKS), CrmWebhook.class);
            if (hooks.isEmpty()) return;
            Map<String, Object> data = new LinkedHashMap<>();
            if (facts != null) for (String k : SAFE_FACTS) if (facts.get(k) != null) data.put(k, facts.get(k));
            data.put("recordType", recordType);
            String org = ctx.org();
            for (CrmWebhook h : hooks) executor.execute(() -> { try { deliver(org, h, event, recordType, recordId, data); } catch (RuntimeException e) { log.warn("CRM webhook {} failed unexpectedly: {}", h.getId(), e.toString()); } });
        } catch (RuntimeException e) { log.warn("CRM webhooks could not be dispatched for {}: {}", event, e.toString()); }
    }

    CrmWebhookDelivery deliver(String org, CrmWebhook h, String event, String recordType, String recordId, Map<String, Object> data) {
        CrmWebhookDelivery d = new CrmWebhookDelivery();
        d.setOrganizationId(org); d.setWebhookId(h.getId()); d.setEvent(event); d.setRecordId(recordId); d.setAt(Instant.now());
        try {
            String host = URI.create(h.getUrl()).getHost();
            if (WebhookSigner.urlProblem(h.getUrl()) != null || !publicHost.test(host)) { d.setStatus("BLOCKED"); d.setMessage("The address points at a private or unreachable network, so nothing was sent."); }
            else {
                long ts = Instant.now().getEpochSecond();
                String id = UUID.randomUUID().toString();
                Map<String, Object> envelope = new LinkedHashMap<>();
                envelope.put("id", id); envelope.put("event", event); envelope.put("occurredAt", Instant.now().toString()); envelope.put("recordType", recordType); envelope.put("recordId", recordId); envelope.put("data", data);
                String body = mapper.writeValueAsString(envelope);
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Content-Type", "application/json"); headers.put("User-Agent", "Prowosma-CRM-Webhook/1");
                headers.put("X-Prowosma-Event", event); headers.put("X-Prowosma-Delivery", id); headers.put("X-Prowosma-Timestamp", String.valueOf(ts));
                headers.put("X-Prowosma-Signature", "sha256=" + WebhookSigner.sign(h.getSecret(), ts, body));
                int code = sender.post(h.getUrl(), headers, body);
                d.setHttpStatus(code);
                boolean ok = code >= 200 && code < 300;
                d.setStatus(ok ? "DELIVERED" : "FAILED"); d.setMessage(ok ? "Received" : "The receiver answered " + code);
            }
        } catch (Exception e) { d.setStatus("FAILED"); d.setMessage("Could not reach the receiver"); }
        store.mongo().insert(d);
        boolean ok = "DELIVERED".equals(d.getStatus());
        Update u = new Update().set("lastDeliveryAt", d.getAt()).set("lastStatus", d.getStatus());
        if (!"PING".equals(event)) {
            if (ok) u.set("consecutiveFailures", 0);
            else {
                int fails = h.getConsecutiveFailures() + 1;
                u.set("consecutiveFailures", fails);
                if (fails >= DISABLE_AFTER) u.set("enabled", false);
            }
        }
        try { store.mongo().updateFirst(Query.query(Criteria.where("_id").is(h.getId()).and("organizationId").is(org)), u, CrmWebhook.class); } catch (RuntimeException e) { log.warn("CRM webhook status not saved: {}", e.toString()); }
        return d;
    }
}
