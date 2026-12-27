package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Service desk extras: assignment groups with round-robin, escalation, canned replies, merge and split, CSAT/NPS, the public web form, and support analytics.
 * Nothing here sends mail: a customer link is shown to the agent to pass on.
 */
@Service
public class CrmDeskPlus {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmServiceDesk desk;

    private CrmSuccessPlans plans;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setPlans(@Lazy CrmSuccessPlans p) { this.plans = p; }

    public CrmDeskPlus(CrmStore store, CrmAudit audit, @Lazy CrmServiceDesk desk) { this.store = store; this.audit = audit; this.desk = desk; }

    private static String token() { byte[] b = new byte[32]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    // ── configuration ────────────────────────────────────────────────────────
    public CrmDeskConfig config(String org) {
        CrmDeskConfig c = store.mongo().findById(org, CrmDeskConfig.class);
        if (c == null) { c = new CrmDeskConfig(); c.setId(org); }
        return c;
    }

    @SuppressWarnings("unchecked")
    public CrmDeskConfig saveConfig(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change service desk settings.");
        CrmDeskConfig c = config(ctx.org());
        if (b.get("groups") instanceof List<?> gl) {
            List<CrmDeskConfig.Group> out = new ArrayList<>(); Set<String> names = new HashSet<>();
            if (gl.size() > 30) throw CrmException.invalid("At most 30 groups.");
            for (Object o : gl) {
                if (!(o instanceof Map<?, ?> m)) continue;
                CrmDeskConfig.Group g = new CrmDeskConfig.Group(); g.setName(s(m.get("name")));
                if (g.getName().isEmpty() || g.getName().length() > 60 || !names.add(g.getName().toLowerCase(Locale.ROOT))) throw CrmException.invalid("Each group needs its own name, up to 60 characters.");
                g.setId(s(m.get("id")).isEmpty() ? UUID.randomUUID().toString().substring(0, 8) : s(m.get("id")));
                if (m.get("members") instanceof List<?> ml) for (Object e : ml) { String em = s(e).toLowerCase(Locale.ROOT); if (!EMAIL.matcher(em).matches()) throw CrmException.invalid("'" + em + "' isn't an email address."); if (!g.getMembers().contains(em)) g.getMembers().add(em); }
                if (g.getMembers().size() > 100) throw CrmException.invalid("At most 100 people per group.");
                out.add(g);
            }
            c.setGroups(out);
        }
        Set<String> ids = new HashSet<>(); c.getGroups().forEach(g -> ids.add(g.getId()));
        if (b.get("routes") instanceof Map<?, ?> rm) {
            Map<String, String> r = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rm.entrySet()) { String cat = s(e.getKey()).toLowerCase(Locale.ROOT), gid = s(e.getValue()); if (cat.isEmpty()) continue; if (!ids.contains(gid)) throw CrmException.invalid("Route '" + cat + "' points at a group that doesn't exist."); r.put(cat, gid); }
            c.setRoutes(r);
        }
        if (b.containsKey("defaultGroupId")) { String g = s(b.get("defaultGroupId")); if (!g.isEmpty() && !ids.contains(g)) throw CrmException.invalid("The default group doesn't exist."); c.setDefaultGroupId(g.isEmpty() ? null : g); }
        c.getRoutes().values().removeIf(g -> !ids.contains(g));
        if (c.getDefaultGroupId() != null && !ids.contains(c.getDefaultGroupId())) c.setDefaultGroupId(null);
        if (b.containsKey("escalateToEmail")) { String e = s(b.get("escalateToEmail")).toLowerCase(Locale.ROOT); if (!e.isEmpty() && !EMAIL.matcher(e).matches()) throw CrmException.invalid("The escalation contact must be an email address."); c.setEscalateToEmail(e.isEmpty() ? null : e); }
        if (b.containsKey("escalateAfterMinutes")) { int m; try { m = Integer.parseInt(s(b.get("escalateAfterMinutes"))); } catch (NumberFormatException e) { throw CrmException.invalid("Minutes must be a whole number."); } if (m < 5 || m > 10080) throw CrmException.invalid("Escalate after 5 minutes to 7 days."); c.setEscalateAfterMinutes(m); }
        if (b.get("escalationEnabled") instanceof Boolean x) c.setEscalationEnabled(x);
        if (b.containsKey("webDefaultAssignee")) { String e = s(b.get("webDefaultAssignee")).toLowerCase(Locale.ROOT); if (!e.isEmpty() && !EMAIL.matcher(e).matches()) throw CrmException.invalid("The web form assignee must be an email address."); c.setWebDefaultAssignee(e.isEmpty() ? null : e); }
        if (b.get("webFormEnabled") instanceof Boolean x) {
            if (x && c.getWebDefaultAssignee() == null) throw CrmException.invalid("Choose who new web tickets are assigned to first.");
            c.setWebFormEnabled(x);
            if (x && c.getWebFormKey() == null) c.setWebFormKey(token().substring(0, 24));
        }
        if (Boolean.TRUE.equals(b.get("rotateWebFormKey"))) c.setWebFormKey(token().substring(0, 24));
        c.setUpdatedBy(ctx.email());
        store.mongo().save(c);
        audit.record(ctx, "UPDATE", "DESK_CONFIG", ctx.org(), Map.of("config", Arrays.asList(null, "changed")), null);
        return c;
    }

    // ── routing ──────────────────────────────────────────────────────────────
    /** Next person in the group, taking turns. The counter moves atomically so two tickets arriving together don't pick the same person. */
    String nextInGroup(String org, CrmDeskConfig.Group g) {
        if (g == null || g.getMembers().isEmpty()) return null;
        org.bson.Document d = store.mongo().findAndModify(Query.query(Criteria.where("_id").is(org + ":rr:" + g.getId())), new Update().inc("n", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true), org.bson.Document.class, "crm_counters");
        long n = d == null ? 1 : ((Number) d.get("n")).longValue();
        return g.getMembers().get((int) ((n - 1) % g.getMembers().size()));
    }

    /** Called when a ticket is created: sets its group and, if nobody was chosen, the next agent in that group. */
    public void route(CrmContext.Ctx ctx, CrmTicket t, boolean ownerChosen) {
        CrmDeskConfig c = config(ctx.org());
        String gid = t.getCategory() == null ? null : c.getRoutes().get(t.getCategory().trim().toLowerCase(Locale.ROOT));
        if (gid == null) gid = c.getDefaultGroupId();
        if (gid == null) return;
        final String fg = gid;
        CrmDeskConfig.Group g = c.getGroups().stream().filter(x -> x.getId().equals(fg)).findFirst().orElse(null);
        if (g == null) return;
        t.setGroupId(g.getId());
        if (!ownerChosen) { String who = nextInGroup(ctx.org(), g); if (who != null) t.setOwnerEmail(who); }
    }

    /** A parent ticket can't be resolved or closed while a child is still open. */
    public void guardParent(CrmContext.Ctx ctx, CrmTicket parent, String newStatus) {
        if (!Set.of("RESOLVED", "CLOSED").contains(newStatus)) return;
        long open = store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("parentId").is(parent.getId()).and("status").nin("RESOLVED", "CLOSED")), CrmTicket.class);
        if (open > 0) throw CrmException.conflict("OPEN_CHILDREN", open + " child ticket(s) are still open. Resolve them first.").with("open", open);
    }

    // ── escalation ───────────────────────────────────────────────────────────
    /** Runs every few minutes. Level 1 flags a breached ticket for the team; level 2, after the configured wait, hands it to the escalation contact. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void escalate() {
        try {
            for (CrmDeskConfig c : store.mongo().find(Query.query(Criteria.where("escalationEnabled").is(true)), CrmDeskConfig.class)) {
                CrmContext.Ctx sys = new CrmContext.Ctx(c.getId(), "system", CrmRole.CRM_ADMIN);
                Instant now = Instant.now();
                Criteria breached = new Criteria().orOperator(
                        Criteria.where("resolutionDueAt").lt(now),
                        new Criteria().andOperator(Criteria.where("responseDueAt").lt(now), Criteria.where("firstResponseAt").is(null)));
                Query q = Query.query(Criteria.where("organizationId").is(c.getId()).and("archived").is(false).and("status").in("OPEN", "IN_PROGRESS").and("escalationLevel").lt(2).andOperator(breached)).limit(200);
                for (CrmTicket t : store.mongo().find(q, CrmTicket.class)) {
                    try { escalateOne(sys, c, t, now); } catch (RuntimeException ignored) { /* a concurrent edit; next run retries */ }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    void escalateOne(CrmContext.Ctx sys, CrmDeskConfig c, CrmTicket t, Instant now) {
        if (t.getEscalationLevel() == 0) {
            t.setEscalationLevel(1); t.setEscalatedAt(now); addNote(t, "system", "Escalated: this ticket has passed its service target.");
        } else if (t.getEscalationLevel() == 1 && t.getEscalatedAt() != null && t.getEscalatedAt().plus(c.getEscalateAfterMinutes(), ChronoUnit.MINUTES).isBefore(now)) {
            if (c.getEscalateToEmail() == null) return;
            String prev = t.getOwnerEmail();
            t.setEscalationLevel(2); t.setEscalatedAt(now); t.setOwnerEmail(c.getEscalateToEmail());
            addNote(t, "system", "Escalated again: still past target, reassigned from " + prev + " to " + c.getEscalateToEmail() + ".");
        } else return;
        store.save(t, sys, null);
        audit.record(sys, "ESCALATE", "TICKET", t.getId(), Map.of("escalationLevel", Arrays.asList(t.getEscalationLevel() - 1, t.getEscalationLevel())), null);
    }

    private static void addNote(CrmTicket t, String author, String body) {
        CrmTicket.Comment n = new CrmTicket.Comment(); n.setId(UUID.randomUUID().toString().substring(0, 8)); n.setAuthor(author); n.setBody(body); n.setInternal(true); n.setAt(Instant.now()); t.getComments().add(n);
    }

    // ── canned replies ───────────────────────────────────────────────────────
    public List<CrmCanned> canned(CrmContext.Ctx ctx) { ctx.require(CrmObject.TICKET, CrmAction.READ); return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(Sort.by("name")).limit(500), CrmCanned.class); }

    public CrmCanned saveCanned(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.TICKET, CrmAction.UPDATE);
        String name = s(b.get("name")), body = s(b.get("body"));
        if (name.isEmpty() || name.length() > 80) throw CrmException.invalid("Give the reply a name of up to 80 characters.");
        if (body.isEmpty() || body.length() > 5000) throw CrmException.invalid("The reply text is required and can be up to 5,000 characters.");
        CrmCanned c;
        if (id == null) { c = new CrmCanned(); c.setOrganizationId(ctx.org()); c.setCreatedBy(ctx.email()); c.setCreatedAt(Instant.now()); }
        else { c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmCanned.class); if (c == null) throw CrmException.notFound("canned reply"); }
        c.setName(name); c.setBody(body); c.setCategory(s(b.get("category")).isEmpty() ? null : s(b.get("category")));
        try { return store.mongo().save(c); }
        catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE", "A canned reply with that name already exists."); }
    }

    public void deleteCanned(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.TICKET, CrmAction.UPDATE);
        if (store.mongo().remove(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmCanned.class).getDeletedCount() == 0) throw CrmException.notFound("canned reply");
    }

    public Map<String, Object> renderCanned(CrmContext.Ctx ctx, String id, String ticketId) {
        ctx.require(CrmObject.TICKET, CrmAction.READ);
        CrmCanned c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmCanned.class);
        if (c == null) throw CrmException.notFound("canned reply");
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, ticketId, "ticket");
        String text = c.getBody().replace("{{ticket.number}}", s(t.getNumber())).replace("{{ticket.subject}}", s(t.getSubject())).replace("{{agent}}", ctx.email());
        return Map.of("text", text);
    }

    // ── merge and split ──────────────────────────────────────────────────────
    public CrmTicket merge(CrmContext.Ctx ctx, String sourceId, String targetId) {
        if (sourceId.equals(targetId)) throw CrmException.invalid("A ticket can't be merged into itself.");
        CrmTicket src = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, sourceId, "ticket");
        CrmTicket dst = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, targetId, "ticket");
        if (src.getMergedInto() != null || dst.getMergedInto() != null) throw CrmException.conflict("ALREADY_MERGED", "One of these tickets was already merged into another.");
        if ("CLOSED".equals(src.getStatus()) || "CLOSED".equals(dst.getStatus())) throw CrmException.conflict("CLOSED", "Closed tickets can't be merged. Reopen them first.");
        if (sourceId.equals(dst.getParentId()) || targetId.equals(src.getParentId())) throw CrmException.conflict("RELATED", "A parent and its child can't be merged.");
        guardParent(ctx, src, "CLOSED");
        for (CrmTicket.Comment c : src.getComments()) {
            CrmTicket.Comment n = new CrmTicket.Comment(); n.setId(UUID.randomUUID().toString().substring(0, 8)); n.setAuthor(c.getAuthor()); n.setInternal(c.isInternal()); n.setAt(c.getAt());
            n.setBody("[From " + src.getNumber() + "] " + c.getBody()); dst.getComments().add(n);
        }
        if (src.getDescription() != null && !src.getDescription().isBlank()) addNote(dst, ctx.email(), "Merged " + src.getNumber() + " (" + src.getSubject() + "): " + src.getDescription());
        else addNote(dst, ctx.email(), "Merged " + src.getNumber() + " (" + src.getSubject() + ") into this ticket.");
        if (dst.getFirstResponseAt() == null && src.getFirstResponseAt() != null) dst.setFirstResponseAt(src.getFirstResponseAt());
        src.setMergedInto(dst.getId()); src.setStatus("CLOSED"); src.setArchived(true); src.setArchivedAt(Instant.now()); src.setResolution("Merged into " + dst.getNumber());
        if (src.getResolvedAt() == null) src.setResolvedAt(Instant.now());
        store.save(dst, ctx, null);
        store.save(src, ctx, null);
        audit.record(ctx, "MERGE", "TICKET", targetId, Map.of("merged", Arrays.asList(null, src.getNumber())), null);
        return desk.ticket(ctx, targetId);
    }

    /** Opens a child ticket under this one, optionally carrying over chosen public comments. */
    @SuppressWarnings("unchecked")
    public CrmTicket split(CrmContext.Ctx ctx, String parentId, Map<String, Object> b) {
        CrmTicket p = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, parentId, "ticket");
        if (Set.of("CLOSED").contains(p.getStatus()) || p.getMergedInto() != null) throw CrmException.conflict("CLOSED", "This ticket can't have new children.");
        if (p.getParentId() != null) throw CrmException.conflict("DEPTH", "Child tickets can't have children of their own.");
        Set<String> pick = new HashSet<>(); if (b.get("commentIds") instanceof List<?> l) for (Object o : l) pick.add(s(o));
        StringBuilder desc = new StringBuilder(s(b.get("description")));
        for (CrmTicket.Comment c : p.getComments()) if (pick.contains(c.getId()) && !c.isInternal()) desc.append(desc.length() > 0 ? "\n\n" : "").append(c.getAuthor()).append(": ").append(c.getBody());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", s(b.get("subject")).isEmpty() ? "Follow-up: " + p.getSubject() : s(b.get("subject")));
        body.put("description", desc.toString()); body.put("priority", b.get("priority") == null ? p.getPriority() : b.get("priority"));
        if (p.getCompanyId() != null) body.put("companyId", p.getCompanyId());
        if (p.getContactId() != null) body.put("contactId", p.getContactId());
        if (p.getCategory() != null) body.put("category", p.getCategory());
        if (b.get("ownerEmail") != null) body.put("ownerEmail", b.get("ownerEmail"));
        CrmTicket child = desk.create(ctx, body);
        CrmTicket stored = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, child.getId(), "ticket");
        stored.setParentId(parentId); store.save(stored, ctx, null);
        audit.record(ctx, "SPLIT", "TICKET", parentId, Map.of("child", Arrays.asList(null, child.getNumber())), null);
        return desk.ticket(ctx, child.getId());
    }

    public List<CrmTicket> children(CrmContext.Ctx ctx, String parentId) {
        store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, parentId, "ticket");
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("parentId").is(parentId)).with(Sort.by("createdAt")).limit(200), CrmTicket.class);
    }

    // ── CSAT / NPS ───────────────────────────────────────────────────────────
    /** Makes a one-time link for the customer to rate the support. Only its hash is kept, so the agent sees it once. Valid for 30 days. */
    public Map<String, Object> csatLink(CrmContext.Ctx ctx, String ticketId) {
        CrmTicket t = store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, ticketId, "ticket");
        if (!Set.of("RESOLVED", "CLOSED").contains(t.getStatus())) throw CrmException.conflict("NOT_RESOLVED", "Ask for feedback after the ticket is resolved.");
        if (t.getCsatScore() != null) throw CrmException.conflict("ANSWERED", "The customer has already answered.");
        String tok = token();
        t.setCsatTokenHash(SignatureRules.sha256(tok)); t.setCsatExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));
        store.save(t, ctx, null);
        return Map.of("path", "/csat/" + tok, "expiresAt", t.getCsatExpiresAt().toString());
    }

    private CrmTicket byToken(String tok) {
        CrmTicket t = tok == null || tok.length() < 20 || tok.length() > 80 ? null : store.mongo().findOne(Query.query(Criteria.where("csatTokenHash").is(SignatureRules.sha256(tok))), CrmTicket.class);
        if (t == null || t.getCsatExpiresAt() == null || t.getCsatExpiresAt().isBefore(Instant.now())) throw CrmException.notFound("feedback link");
        com.prowosma.backend.config.TenantGate.require(t.getOrganizationId());
        return t;
    }

    public Map<String, Object> csatView(String tok) { CrmTicket t = byToken(tok); return Map.of("number", s(t.getNumber()), "subject", s(t.getSubject()), "answered", t.getCsatScore() != null); }

    public Map<String, Object> csatAnswer(String tok, Map<String, Object> b) {
        CrmTicket t = byToken(tok);
        int score, nps = -1;
        try { score = Integer.parseInt(s(b.get("score"))); } catch (NumberFormatException e) { throw CrmException.invalid("Choose a score from 1 to 5."); }
        if (score < 1 || score > 5) throw CrmException.invalid("Choose a score from 1 to 5.");
        if (!s(b.get("nps")).isEmpty()) { try { nps = Integer.parseInt(s(b.get("nps"))); } catch (NumberFormatException e) { throw CrmException.invalid("The recommendation score is 0 to 10."); } if (nps < 0 || nps > 10) throw CrmException.invalid("The recommendation score is 0 to 10."); }
        String comment = s(b.get("comment")); if (comment.length() > 1000) throw CrmException.invalid("Please keep the comment under 1,000 characters.");
        // only the first answer counts: the update succeeds only while csatScore is still empty
        Update u = new Update().set("csatScore", score).set("csatAt", Instant.now()).set("csatComment", comment.isEmpty() ? null : comment).unset("csatTokenHash");
        if (nps >= 0) u.set("npsScore", nps);
        var r = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("csatScore").is(null)), u, CrmTicket.class);
        if (r.getModifiedCount() == 0) throw CrmException.conflict("ANSWERED", "Thank you, your answer was already recorded.");
        if (plans != null) plans.onSurveyAnswer(t.getOrganizationId(), plans.companyOfTicket(t), score, nps);
        return Map.of("thanks", true);
    }

    // ── web-to-ticket ────────────────────────────────────────────────────────
    public Map<String, Object> webSubmit(String formKey, Map<String, Object> b, String ip) {
        CrmDeskConfig c = formKey == null || formKey.length() < 16 ? null : store.mongo().findOne(Query.query(Criteria.where("webFormKey").is(formKey).and("webFormEnabled").is(true)), CrmDeskConfig.class);
        if (c == null) throw CrmException.notFound("support form");
        com.prowosma.backend.config.TenantGate.require(c.getId());
        if (!s(b.get("website")).isEmpty()) return Map.of("received", true); // hidden field only bots fill in
        String name = s(b.get("name")), email = s(b.get("email")).toLowerCase(Locale.ROOT), subject = s(b.get("subject")), msg = s(b.get("message"));
        if (!EMAIL.matcher(email).matches() || email.length() > 200) throw CrmException.invalid("Enter a valid email address so we can reply.");
        if (subject.isEmpty() || subject.length() > 200) throw CrmException.invalid("Add a subject of up to 200 characters.");
        if (msg.isEmpty() || msg.length() > 5000) throw CrmException.invalid("Describe the problem in up to 5,000 characters.");
        if (name.length() > 120) throw CrmException.invalid("That name is too long.");
        long lastHour = store.mongo().count(Query.query(Criteria.where("organizationId").is(c.getId()).and("channel").is("WEB").and("createdAt").gte(Instant.now().minus(1, ChronoUnit.HOURS))), CrmTicket.class);
        if (lastHour >= 100) throw CrmException.conflict("BUSY", "We're getting a lot of requests right now. Please try again later.");
        long sameSender = store.mongo().count(Query.query(Criteria.where("organizationId").is(c.getId()).and("channel").is("WEB").and("customFields.requesterEmail").is(email).and("createdAt").gte(Instant.now().minus(1, ChronoUnit.HOURS))), CrmTicket.class);
        if (sameSender >= 5) throw CrmException.conflict("TOO_MANY", "You've sent several requests already. We'll reply to those first.");
        CrmContext.Ctx sys = new CrmContext.Ctx(c.getId(), "system", CrmRole.CRM_ADMIN);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", subject); body.put("description", msg); body.put("channel", "WEB"); body.put("ownerEmail", c.getWebDefaultAssignee());
        body.put("customFields", new LinkedHashMap<>(Map.of("requesterEmail", email, "requesterName", name)));
        CrmTicket t = desk.create(sys, body);
        return Map.of("received", true, "number", s(t.getNumber()));
    }

    // ── analytics ────────────────────────────────────────────────────────────
    public Map<String, Object> analytics(CrmContext.Ctx ctx, int days) {
        ctx.require(CrmObject.TICKET, CrmAction.READ);
        int d = Math.max(1, Math.min(days, 365));
        Instant since = Instant.now().minus(d, ChronoUnit.DAYS);
        var scan = store.scan(CrmTicket.class, ctx, CrmObject.TICKET, Criteria.where("createdAt").gte(since), 5000);
        Map<String, Integer> byStatus = new TreeMap<>(); Map<String, Integer> byPriority = new TreeMap<>();
        Map<String, long[]> agents = new TreeMap<>(); // resolved, firstResponseCount, firstResponseSeconds, csatCount, csatSum, breached
        long csatN = 0, csatSum = 0, prom = 0, det = 0, npsN = 0, breached = 0, escalated = 0;
        Instant now = Instant.now();
        for (CrmTicket t : scan.items()) {
            if (t.getMergedInto() != null) continue;
            byStatus.merge(t.getStatus(), 1, Integer::sum); byPriority.merge(t.getPriority(), 1, Integer::sum);
            long[] a = agents.computeIfAbsent(t.getOwnerEmail() == null ? "(unassigned)" : t.getOwnerEmail(), k -> new long[6]);
            if ("RESOLVED".equals(t.getStatus()) || "CLOSED".equals(t.getStatus())) a[0]++;
            if (t.getFirstResponseAt() != null && t.getCreatedAt() != null) { a[1]++; a[2] += Math.max(0, java.time.Duration.between(t.getCreatedAt(), t.getFirstResponseAt()).getSeconds()); }
            if (t.getCsatScore() != null) { csatN++; csatSum += t.getCsatScore(); a[3]++; a[4] += t.getCsatScore(); }
            if (t.getNpsScore() != null) { npsN++; if (t.getNpsScore() >= 9) prom++; else if (t.getNpsScore() <= 6) det++; }
            boolean late = t.getResolutionDueAt() != null && (t.getResolvedAt() != null ? t.getResolvedAt().isAfter(t.getResolutionDueAt()) : t.getResolutionDueAt().isBefore(now));
            if (late) { breached++; a[5]++; }
            if (t.getEscalationLevel() > 0) escalated++;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        agents.forEach((k, a) -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("agent", k); m.put("resolved", a[0]); m.put("avgFirstResponseMinutes", a[1] == 0 ? null : Math.round(a[2] / 60.0 / a[1])); m.put("avgCsat", a[3] == 0 ? null : Math.round(a[4] * 10.0 / a[3]) / 10.0); m.put("breached", a[5]); rows.add(m); });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", d); out.put("tickets", scan.items().size()); out.put("partial", scan.partial()); out.put("byStatus", byStatus); out.put("byPriority", byPriority);
        out.put("breached", breached); out.put("escalated", escalated);
        out.put("csatResponses", csatN); out.put("avgCsat", csatN == 0 ? null : Math.round(csatSum * 10.0 / csatN) / 10.0);
        out.put("npsResponses", npsN); out.put("nps", npsN == 0 ? null : Math.round((prom - det) * 100.0 / npsN));
        out.put("agents", rows);
        return out;
    }
}
