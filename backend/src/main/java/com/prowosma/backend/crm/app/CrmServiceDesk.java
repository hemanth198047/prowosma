package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Support tickets with response/resolution targets, and the knowledge base. */
@Service
public class CrmServiceDesk {
    static final Set<String> TICKET_FIELDS = Set.of("subject", "description", "companyId", "contactId", "dealId", "priority", "channel", "category", "ownerEmail", "tags", "customFields");
    public static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    static final Set<String> STATUSES = Set.of("OPEN", "IN_PROGRESS", "WAITING_CUSTOMER", "RESOLVED", "CLOSED");
    static final Set<String> ARTICLE_FIELDS = Set.of("title", "body", "category", "tags", "visibility");

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmAutomation automation;

    /** Set by Spring after construction (lazy, because the extras call back into this service). Absent in hand-built tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false) @org.springframework.context.annotation.Lazy
    private CrmDeskPlus plus;

    public CrmServiceDesk(CrmStore store, CrmAudit audit, CrmAutomation automation) { this.store = store; this.audit = audit; this.automation = automation; }

    // ── support tiers ────────────────────────────────────────────────────────
    public CrmSlaTiers tiers(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.TICKET, CrmAction.READ);
        CrmSlaTiers t = store.mongo().findById(ctx.org(), CrmSlaTiers.class);
        if (t == null) { t = new CrmSlaTiers(); t.setId(ctx.org()); }
        return t;
    }

    /** Replaces the tiers and the company assignments. Targets are whole hours; the response target can't be longer than the resolution target. */
    public CrmSlaTiers saveTiers(CrmContext.Ctx ctx, Map<String, Object> body) {
        if (!ctx.admin()) throw CrmException.forbidden("Only CRM administrators can change support tiers.");
        CrmSlaTiers t = new CrmSlaTiers(); t.setId(ctx.org()); t.setUpdatedBy(ctx.email());
        if (!(body.get("tiers") instanceof List<?> raw)) throw CrmException.invalid("Send the tiers as a list.");
        if (raw.size() > 10) throw CrmException.invalid("Use at most 10 tiers.");
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Object o : raw) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("Each tier needs a name and targets.");
            String name = m.get("name") == null ? "" : String.valueOf(m.get("name")).trim();
            if (name.isEmpty() || name.length() > 40) throw CrmException.invalid("Give each tier a name of up to 40 characters.");
            if (!names.add(name.toLowerCase(java.util.Locale.ROOT))) throw CrmException.invalid("Two tiers are called " + name + ".");
            CrmSlaTiers.Tier tier = new CrmSlaTiers.Tier(); tier.setName(name);
            if (m.get("targets") instanceof Map<?, ?> tg) for (var e : tg.entrySet()) {
                String pr = String.valueOf(e.getKey());
                if (!PRIORITIES.contains(pr)) throw CrmException.invalid("A target's priority is LOW, MEDIUM, HIGH or URGENT.");
                if (!(e.getValue() instanceof Map<?, ?> v)) throw CrmException.invalid("Give the response and resolution hours for " + pr + ".");
                int resp, reso;
                try { resp = Integer.parseInt(String.valueOf(v.get("responseHours"))); reso = Integer.parseInt(String.valueOf(v.get("resolutionHours"))); } catch (NumberFormatException x) { throw CrmException.invalid("Enter whole hours for " + pr + "."); }
                if (resp < 1 || reso < 1 || resp > 2000 || reso > 2000) throw CrmException.invalid("Hours must be from 1 to 2000.");
                if (resp > reso) throw CrmException.invalid("For " + pr + ", the response target can't be longer than the resolution target.");
                CrmSlaTiers.Target target = new CrmSlaTiers.Target(); target.setResponseHours(resp); target.setResolutionHours(reso);
                tier.getTargets().put(pr, target);
            }
            t.getTiers().add(tier);
        }
        if (body.get("assignments") instanceof Map<?, ?> as) for (var e : as.entrySet()) {
            String company = String.valueOf(e.getKey()), tierName = e.getValue() == null ? "" : String.valueOf(e.getValue()).trim();
            if (tierName.isEmpty()) continue;
            if (!names.contains(tierName.toLowerCase(java.util.Locale.ROOT))) throw CrmException.invalid("There is no tier called " + tierName + ".");
            if (!store.mongo().exists(Query.query(Criteria.where("_id").is(company).and("organizationId").is(ctx.org())), CrmCompany.class)) throw CrmException.invalid("One of those companies doesn't exist.");
            t.getAssignments().put(company, t.getTiers().stream().filter(x -> x.getName().equalsIgnoreCase(tierName)).findFirst().get().getName());
        }
        store.mongo().save(t);
        return t;
    }

    /** The targets for a ticket: its company's tier for this priority if there is one, else the standard targets. */
    SlaPolicy.Targets targetsFor(String org, String companyId, String priority) {
        SlaPolicy.Targets standard = SlaPolicy.targets(priority);
        if (companyId == null || companyId.isBlank()) return standard;
        CrmSlaTiers t = store.mongo().findById(org, CrmSlaTiers.class);
        String tierName = t == null ? null : t.getAssignments().get(companyId);
        if (tierName == null) return standard;
        for (CrmSlaTiers.Tier tier : t.getTiers()) {
            CrmSlaTiers.Target x = tier.getName().equals(tierName) ? tier.getTargets().get(priority) : null;
            if (x != null) return new SlaPolicy.Targets(java.time.Duration.ofHours(x.getResponseHours()), java.time.Duration.ofHours(x.getResolutionHours()));
        }
        return standard;
    }

    // ── support hours ────────────────────────────────────────────────────────
    public CrmSlaHours hours(CrmContext.Ctx ctx) {
        CrmSlaHours h = store.mongo().findById(ctx.org(), CrmSlaHours.class);
        if (h == null) { h = new CrmSlaHours(); h.setId(ctx.org()); }
        return h;
    }

    public CrmSlaHours saveHours(CrmContext.Ctx ctx, Map<String, Object> body) {
        if (!ctx.admin()) throw CrmException.forbidden("Only CRM administrators can change support hours.");
        CrmSlaHours h = hours(ctx);
        try {
            java.time.LocalTime open = java.time.LocalTime.parse(String.valueOf(body.getOrDefault("startTime", h.getStartTime())).trim()), close = java.time.LocalTime.parse(String.valueOf(body.getOrDefault("endTime", h.getEndTime())).trim());
            if (!close.isAfter(open)) throw CrmException.invalid("The day must end after it starts.");
            h.setStartTime(open.toString()); h.setEndTime(close.toString());
        } catch (java.time.DateTimeException e) { throw CrmException.invalid("Enter times such as 09:00."); }
        if (body.get("workdays") instanceof List<?> l) {
            List<Integer> days = new ArrayList<>();
            for (Object o : l) { try { int d = Integer.parseInt(String.valueOf(o)); if (d < 1 || d > 7) throw new NumberFormatException(); if (!days.contains(d)) days.add(d); } catch (NumberFormatException e) { throw CrmException.invalid("Days are 1 (Monday) to 7 (Sunday)."); } }
            if (days.isEmpty()) throw CrmException.invalid("Choose at least one working day.");
            h.setWorkdays(days);
        }
        if (body.get("timezone") != null) { try { java.time.ZoneId.of(String.valueOf(body.get("timezone")).trim()); h.setTimezone(String.valueOf(body.get("timezone")).trim()); } catch (RuntimeException e) { throw CrmException.invalid("Use a time zone such as Asia/Kolkata."); } }
        if (body.get("enabled") != null) h.setEnabled(Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        h.setUpdatedBy(ctx.email());
        store.mongo().save(h);
        return h;
    }

    /** The due time for a new target. Applies to tickets created or re-prioritised from now on; existing due times are left as they were. */
    private Instant slaDue(String org, Instant start, java.time.Duration target, long paused) {
        CrmSlaHours h = store.mongo().findById(org, CrmSlaHours.class);
        if (h == null || !h.isEnabled()) return SlaPolicy.due(start, target, paused);
        return SlaPolicy.dueInHours(start, target, paused, java.time.LocalTime.parse(h.getStartTime()), java.time.LocalTime.parse(h.getEndTime()), h.getWorkdays(), java.time.ZoneId.of(h.getTimezone()));
    }

    // ── tickets ──────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmTicket> tickets(CrmContext.Ctx ctx, String q, String status, String priority, String companyId, int page, int size) {
        List<Criteria> parts = new ArrayList<>();
        if (status != null && !status.isBlank()) parts.add(Criteria.where("status").is(status));
        if (priority != null && !priority.isBlank()) parts.add(Criteria.where("priority").is(priority));
        if (companyId != null && !companyId.isBlank()) parts.add(Criteria.where("companyId").is(companyId));
        CrmStore.Page<CrmTicket> pg = store.page(CrmTicket.class, ctx, CrmObject.TICKET, CrmStore.and(parts.toArray(Criteria[]::new)), q, List.of("subject", "number"), false, "createdAt", true, page, size);
        pg.items().forEach(this::decorate);
        return pg;
    }

    public CrmTicket ticket(CrmContext.Ctx ctx, String id) { CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, id, "ticket"); decorate(t); return t; }

    public CrmTicket create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.TICKET, CrmAction.CREATE);
        CrmTicket t = store.create(CrmTicket.class, body, ctx.can(CrmObject.TICKET, CrmAction.ASSIGN) ? TICKET_FIELDS : CrmParties.without(TICKET_FIELDS, "ownerEmail"));
        if (t.getSubject() == null || t.getSubject().isBlank()) throw CrmException.invalid("Give the ticket a subject.");
        t.setSubject(t.getSubject().trim());
        if (!PRIORITIES.contains(t.getPriority())) throw CrmException.invalid("Priority is LOW, MEDIUM, HIGH or URGENT.");
        if (t.getCompanyId() != null && !t.getCompanyId().isBlank()) store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, t.getCompanyId(), "company"); else t.setCompanyId(null);
        if (t.getContactId() != null && !t.getContactId().isBlank()) store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, t.getContactId(), "contact"); else t.setContactId(null);
        Instant now = Instant.now();
        SlaPolicy.Targets tg = targetsFor(ctx.org(), t.getCompanyId(), t.getPriority());
        t.setResponseDueAt(slaDue(ctx.org(), now, tg.response(), 0)); t.setResolutionDueAt(slaDue(ctx.org(), now, tg.resolution(), 0));
        t.setNumber(String.format("T-%05d", store.nextNumber(ctx.org(), "ticket")));
        t.setStatus("OPEN");
        if (plus != null) plus.route(ctx, t, body.get("ownerEmail") != null && !String.valueOf(body.get("ownerEmail")).isBlank());
        CrmTicket saved = store.insert(t, ctx, CrmObject.TICKET);
        audit.record(ctx, "CREATE", "TICKET", saved.getId(), Map.of("number", Arrays.asList(null, saved.getNumber()), "priority", Arrays.asList(null, saved.getPriority())), null);
        automation.fire(ctx, "TICKET_CREATED", "TICKET", saved.getId(), saved);
        decorate(saved);
        return saved;
    }

    /** Changing priority restarts the targets from now (and is audited), so urgent tickets can't quietly keep a relaxed deadline. */
    public CrmTicket update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "ticket");
        if ("CLOSED".equals(t.getStatus())) throw CrmException.conflict("CLOSED", "This ticket is closed. Reopen it to change it.");
        String priorityBefore = t.getPriority();
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.TICKET, CrmAction.ASSIGN);
        Map<String, Object> changes = store.patch(t, body, ctx.can(CrmObject.TICKET, CrmAction.ASSIGN) ? TICKET_FIELDS : CrmParties.without(TICKET_FIELDS, "ownerEmail"));
        if (t.getSubject() == null || t.getSubject().isBlank()) throw CrmException.invalid("Give the ticket a subject.");
        if (!PRIORITIES.contains(t.getPriority())) throw CrmException.invalid("Priority is LOW, MEDIUM, HIGH or URGENT.");
        if (!priorityBefore.equals(t.getPriority())) {
            SlaPolicy.Targets tg = targetsFor(ctx.org(), t.getCompanyId(), t.getPriority());
            Instant from = t.getCreatedAt() == null ? Instant.now() : t.getCreatedAt();
            if (t.getFirstResponseAt() == null) t.setResponseDueAt(slaDue(ctx.org(), from, tg.response(), t.getPausedSeconds()));
            t.setResolutionDueAt(slaDue(ctx.org(), from, tg.resolution(), t.getPausedSeconds()));
        }
        CrmTicket saved = store.save(t, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "TICKET", id, changes, null);
        decorate(saved);
        return saved;
    }

    public CrmTicket setStatus(CrmContext.Ctx ctx, String id, String status, String resolution) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "ticket");
        if (status == null || !STATUSES.contains(status)) throw CrmException.invalid("Choose a valid ticket status.");
        String before = t.getStatus();
        if (before.equals(status)) return decorateReturn(t);
        if ("CLOSED".equals(before) && !"OPEN".equals(status)) throw CrmException.conflict("CLOSED", "A closed ticket can only be reopened.");
        if ("RESOLVED".equals(status) && (resolution == null || resolution.isBlank())) throw CrmException.invalid("Describe how this was resolved.");
        if ("CLOSED".equals(status) && !"RESOLVED".equals(before)) throw CrmException.conflict("NOT_RESOLVED", "Resolve the ticket before closing it.");
        if (plus != null) plus.guardParent(ctx, t, status);
        Instant now = Instant.now();
        if ("WAITING_CUSTOMER".equals(before) && t.getWaitingSince() != null) {
            long paused = java.time.Duration.between(t.getWaitingSince(), now).getSeconds();
            t.setPausedSeconds(t.getPausedSeconds() + paused);
            t.setResolutionDueAt(t.getResolutionDueAt().plusSeconds(paused));
            if (t.getFirstResponseAt() == null && t.getResponseDueAt() != null) t.setResponseDueAt(t.getResponseDueAt().plusSeconds(paused));
            t.setWaitingSince(null);
        }
        if ("WAITING_CUSTOMER".equals(status)) t.setWaitingSince(now);
        if ("RESOLVED".equals(status)) { t.setResolvedAt(now); t.setResolution(resolution.trim()); }
        if ("OPEN".equals(status) && Set.of("RESOLVED", "CLOSED").contains(before)) { t.setResolvedAt(null); }
        t.setStatus(status);
        CrmTicket saved = store.save(t, ctx, null);
        audit.record(ctx, "STATUS", "TICKET", id, Map.of("status", Arrays.asList(before, status)), resolution);
        decorate(saved);
        return saved;
    }

    /** A public reply by an agent counts as the first response. Internal notes don't. */
    public CrmTicket comment(CrmContext.Ctx ctx, String id, String body, boolean internal) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "ticket");
        if ("CLOSED".equals(t.getStatus())) throw CrmException.conflict("CLOSED", "This ticket is closed. Reopen it to add to it.");
        if (body == null || body.isBlank()) throw CrmException.invalid("Write something first.");
        if (body.length() > 10_000) throw CrmException.invalid("That comment is too long (10,000 characters at most).");
        CrmTicket.Comment c = new CrmTicket.Comment();
        c.setId(UUID.randomUUID().toString().substring(0, 8)); c.setAuthor(ctx.email()); c.setBody(body.trim()); c.setInternal(internal); c.setAt(Instant.now());
        t.getComments().add(c);
        if (!internal && t.getFirstResponseAt() == null) { t.setFirstResponseAt(c.getAt()); if ("OPEN".equals(t.getStatus())) t.setStatus("IN_PROGRESS"); }
        CrmTicket saved = store.save(t, ctx, null);
        audit.record(ctx, internal ? "NOTE" : "REPLY", "TICKET", id, Map.of("commentId", Arrays.asList(null, c.getId())), null);
        decorate(saved);
        return saved;
    }

    private CrmTicket decorateReturn(CrmTicket t) { decorate(t); return t; }

    private void decorate(CrmTicket t) {
        Instant now = Instant.now();
        Instant created = t.getCreatedAt() == null ? now : t.getCreatedAt();
        if (t.getResponseDueAt() != null) t.setResponseState(SlaPolicy.state(created, t.getResponseDueAt(), t.getFirstResponseAt(), now).name());
        if (t.getResolutionDueAt() != null) {
            Instant effectiveNow = "WAITING_CUSTOMER".equals(t.getStatus()) && t.getWaitingSince() != null ? t.getWaitingSince() : now; // time on hold doesn't count
            t.setResolutionState(SlaPolicy.state(created, t.getResolutionDueAt(), t.getResolvedAt(), effectiveNow).name());
        }
    }

    // ── knowledge base ───────────────────────────────────────────────────────
    public CrmStore.Page<CrmArticle> articles(CrmContext.Ctx ctx, String q, int page, int size) {
        Criteria extra = ctx.can(CrmObject.KNOWLEDGE, CrmAction.UPDATE) ? null : Criteria.where("status").is("PUBLISHED"); // readers only see published articles
        return store.page(CrmArticle.class, ctx, CrmObject.KNOWLEDGE, extra, q, List.of("title", "body", "category"), false, "updatedAt", true, page, size);
    }

    public CrmArticle article(CrmContext.Ctx ctx, String id) {
        CrmArticle a = store.load(CrmArticle.class, ctx, CrmObject.KNOWLEDGE, CrmAction.READ, id, "article");
        if (!"PUBLISHED".equals(a.getStatus()) && !ctx.can(CrmObject.KNOWLEDGE, CrmAction.UPDATE)) throw CrmException.notFound("article");
        return a;
    }

    public CrmArticle createArticle(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.KNOWLEDGE, CrmAction.CREATE);
        CrmArticle a = store.create(CrmArticle.class, body, ARTICLE_FIELDS);
        if (a.getTitle() == null || a.getTitle().isBlank()) throw CrmException.invalid("An article needs a title.");
        a.setTitle(a.getTitle().trim());
        checkVisibility(a);
        CrmArticle saved = store.insert(a, ctx, CrmObject.KNOWLEDGE);
        audit.record(ctx, "CREATE", "ARTICLE", saved.getId(), Map.of("title", Arrays.asList(null, saved.getTitle())), null);
        return saved;
    }

    public CrmArticle updateArticle(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmArticle a = store.load(CrmArticle.class, ctx, CrmObject.KNOWLEDGE, CrmAction.UPDATE, id, "article");
        Map<String, Object> changes = store.patch(a, body, ARTICLE_FIELDS);
        if (a.getTitle() == null || a.getTitle().isBlank()) throw CrmException.invalid("An article needs a title.");
        checkVisibility(a);
        CrmArticle saved = store.save(a, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "ARTICLE", id, changes, null);
        return saved;
    }

    /** INTERNAL articles stay inside the CRM; PORTAL ones are also shown to signed-in portal customers (and used by the opt-in chatbot) once published. */
    private static void checkVisibility(CrmArticle a) {
        if (a.getVisibility() == null || !Set.of("INTERNAL", "PORTAL").contains(a.getVisibility())) throw CrmException.invalid("Visibility is INTERNAL or PORTAL.");
    }

    public CrmArticle setPublished(CrmContext.Ctx ctx, String id, boolean publish) {
        CrmArticle a = store.load(CrmArticle.class, ctx, CrmObject.KNOWLEDGE, CrmAction.UPDATE, id, "article");
        if (publish && (a.getBody() == null || a.getBody().trim().length() < 20)) throw CrmException.invalid("Write the article (at least a couple of sentences) before publishing it.");
        a.setStatus(publish ? "PUBLISHED" : "DRAFT"); a.setPublishedAt(publish ? Instant.now() : null);
        CrmArticle saved = store.save(a, ctx, null);
        audit.record(ctx, publish ? "PUBLISH" : "UNPUBLISH", "ARTICLE", id, Map.of("status", Arrays.asList(publish ? "DRAFT" : "PUBLISHED", saved.getStatus())), null);
        return saved;
    }
}
