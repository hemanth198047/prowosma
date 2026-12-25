package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrHelpdeskSla;
import com.prowosma.backend.hr.model.HrHelpdeskTicket;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * HR helpdesk (HR-015): an employee asks HR something and HR replies in a thread. Only the person who asked and HR administrators see a ticket; managers do not.
 * A closed ticket takes no more messages; raise a new one.
 */
@Service
public class HrHelpdesk {
    private static final Set<String> CATEGORIES = Set.of("PAYROLL", "LEAVE", "BENEFITS", "POLICY", "LETTER", "OTHER");
    private final MongoTemplate mongo;
    private final HrContext context;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private com.prowosma.backend.service.EmailService email;

    private final HrDocuments files;
    private final com.prowosma.backend.service.FileStorageService storage;
    static final int MAX_ATTACHMENTS = 5;

    public HrHelpdesk(MongoTemplate mongo, HrContext context, HrDocuments files, com.prowosma.backend.service.FileStorageService storage) { this.mongo = mongo; this.context = context; this.files = files; this.storage = storage; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> view(HrHelpdeskTicket t, HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("category", t.getCategory()); m.put("subject", t.getSubject()); m.put("status", t.getStatus()); m.put("createdAt", t.getCreatedAt().toString());
        m.put("mine", t.getRaisedById().equals(c.employeeId()));
        if (c.admin() && !t.getRaisedById().equals(c.employeeId())) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(t.getRaisedById())), HrEmployee.class);
            m.put("raisedBy", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        }
        m.put("assignee", t.getAssigneeEmail() == null ? null : assigneeName(t));
        if (c.admin()) {
            m.put("assigneeEmail", t.getAssigneeEmail());
            m.put("dueAt", t.getDueAt() == null ? null : t.getDueAt().toString());
            m.put("firstResponseAt", t.getFirstResponseAt() == null ? null : t.getFirstResponseAt().toString());
            m.put("overdue", t.getDueAt() != null && t.getFirstResponseAt() == null && !"CLOSED".equals(t.getStatus()) && Instant.now().isAfter(t.getDueAt()));
            m.put("repliedLate", t.getDueAt() != null && t.getFirstResponseAt() != null && t.getFirstResponseAt().isAfter(t.getDueAt()));
        }
        List<Map<String, Object>> msgs = new ArrayList<>();
        for (HrHelpdeskTicket.Message x : t.getMessages()) msgs.add(Map.of("by", x.isFromHr() ? "HR" : "Employee", "fromHr", x.isFromHr(), "text", x.getText(), "at", x.getAt().toString()));
        m.put("messages", msgs);
        List<Map<String, Object>> atts = new ArrayList<>();
        for (HrHelpdeskTicket.Attachment x : t.getAttachments()) { Map<String, Object> a = new LinkedHashMap<>(); a.put("id", x.getId()); a.put("name", x.getName()); a.put("size", x.getSize()); a.put("by", x.isFromHr() ? "HR" : "Employee"); a.put("at", x.getAt().toString()); atts.add(a); }
        m.put("attachments", atts);
        return m;
    }

    private static String text(Object o, int max, String code, String msg) {
        String s = o == null ? "" : String.valueOf(o).trim();
        if (s.isEmpty() || s.length() > max) throw HrException.invalid(code, msg);
        return s;
    }

    public Map<String, Object> raise(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        String cat = b.get("category") == null ? "OTHER" : String.valueOf(b.get("category"));
        if (!CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "The category is one of " + new TreeSet<>(CATEGORIES) + ".");
        HrHelpdeskTicket t = new HrHelpdeskTicket();
        t.setId(UUID.randomUUID().toString()); t.setOrganizationId(c.org()); t.setRaisedById(c.employeeId()); t.setCategory(cat);
        t.setSubject(text(b.get("subject"), 120, "INVALID_SUBJECT", "Enter a subject of up to 120 characters."));
        HrHelpdeskTicket.Message m = new HrHelpdeskTicket.Message(); m.setBy(c.email()); m.setFromHr(false); m.setAt(Instant.now());
        m.setText(text(b.get("message"), 3000, "INVALID_MESSAGE", "Write your question, in up to 3,000 characters."));
        t.getMessages().add(m); t.setCreatedAt(Instant.now()); t.setUpdatedAt(Instant.now());
        HrHelpdeskSla sla = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), HrHelpdeskSla.class);
        Integer hours = sla == null ? null : sla.getHoursByCategory().get(cat);
        if (hours != null && hours > 0) t.setDueAt(t.getCreatedAt().plusSeconds(hours * 3600L));
        mongo.insert(t);
        tellHr(c, t, "A new HR helpdesk ticket");
        return view(t, c);
    }

    /** "mine": what I asked. "all": every ticket from others, HR only, optionally by status. */
    public List<Map<String, Object>> list(HrContext.Ctx c, String scope, String status) {
        Query q = Query.query(org(c.org()));
        if ("all".equals(scope)) { c.requireAdmin(); if (c.employeeId() != null) q.addCriteria(Criteria.where("raisedById").ne(c.employeeId())); }
        else { if (c.employeeId() == null) return List.of(); q.addCriteria(Criteria.where("raisedById").is(c.employeeId())); }
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrHelpdeskTicket t : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(300), HrHelpdeskTicket.class)) out.add(view(t, c));
        return out;
    }

    private HrHelpdeskTicket load(HrContext.Ctx c, String id) {
        HrHelpdeskTicket t = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrHelpdeskTicket.class);
        boolean mine = t != null && t.getRaisedById().equals(c.employeeId());
        if (t == null || !(mine || c.admin())) throw HrException.notFound("ticket");
        return t;
    }

    /** The asker writes (status goes back to OPEN); HR writes (status becomes ANSWERED). HR cannot answer their own ticket. */
    public Map<String, Object> reply(HrContext.Ctx c, String id, String body) {
        HrHelpdeskTicket t = load(c, id);
        boolean mine = t.getRaisedById().equals(c.employeeId());
        String txt = text(body, 3000, "INVALID_MESSAGE", "Write your message, in up to 3,000 characters.");
        HrHelpdeskTicket.Message m = new HrHelpdeskTicket.Message(); m.setBy(c.email()); m.setFromHr(!mine); m.setText(txt); m.setAt(Instant.now());
        Update u = new Update().push("messages", m).set("status", mine ? "OPEN" : "ANSWERED").set("updatedAt", Instant.now());
        Query claim = Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED"));
        HrHelpdeskTicket done = mongo.findAndModify(claim, u, FindAndModifyOptions.options().returnNew(true), HrHelpdeskTicket.class);
        if (done == null) throw HrException.conflict("CLOSED", "This ticket is closed. Raise a new one.");
        if (!mine && done.getFirstResponseAt() == null)
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("firstResponseAt").is(null)), new Update().set("firstResponseAt", m.getAt()), HrHelpdeskTicket.class);
        notifyAfterReply(c, done, mine);
        return view(done, c);
    }

    /** Either side can close it once answered; HR can close at any point. */
    public Map<String, Object> close(HrContext.Ctx c, String id) {
        HrHelpdeskTicket t = load(c, id);
        boolean mine = t.getRaisedById().equals(c.employeeId());
        if (mine && !"ANSWERED".equals(t.getStatus())) throw HrException.conflict("NOT_ANSWERED", "You can close your ticket once HR has answered it.");
        HrHelpdeskTicket done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED")), new Update().set("status", "CLOSED").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrHelpdeskTicket.class);
        if (done == null) throw HrException.conflict("CLOSED", "This ticket is already closed.");
        return view(done, c);
    }

    private String assigneeName(HrHelpdeskTicket t) {
        HrEmployee e = mongo.findOne(Query.query(org(t.getOrganizationId()).and("workEmail").is(t.getAssigneeEmail())), HrEmployee.class);
        return e == null ? t.getAssigneeEmail() : (e.getFirstName() + " " + e.getLastName()).trim();
    }

    /** HR hands a ticket to a named HR person, or clears the assignment with a blank email. The person must be a workspace owner, admin or HR administrator. */
    public Map<String, Object> assign(HrContext.Ctx c, String id, String assigneeEmail) {
        c.requireAdmin();
        HrHelpdeskTicket t = load(c, id);
        String who = assigneeEmail == null ? "" : assigneeEmail.trim().toLowerCase(Locale.ROOT);
        if (!who.isEmpty() && !context.isAdminEmail(c.org(), who)) throw HrException.invalid("NOT_HR", "Only a workspace admin or an HR administrator can look after a ticket.");
        HrEmployee asker = mongo.findOne(Query.query(org(c.org()).and("_id").is(t.getRaisedById())), HrEmployee.class);
        if (!who.isEmpty() && asker != null && who.equalsIgnoreCase(asker.getWorkEmail())) throw HrException.invalid("SELF_ASSIGN", "A ticket can't be handed to the person who raised it; they can't answer it.");
        Update u = new Update().set("updatedAt", Instant.now());
        if (who.isEmpty()) u.unset("assigneeEmail"); else u.set("assigneeEmail", who);
        HrHelpdeskTicket done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED")), u, FindAndModifyOptions.options().returnNew(true), HrHelpdeskTicket.class);
        if (done == null) throw HrException.conflict("CLOSED", "This ticket is closed.");
        if (!who.isEmpty() && !who.equals(c.email()) && email != null) {
            try { email.sendHtmlEmailForWorkspace(c.org(), who, "", "An HR helpdesk ticket was assigned to you", "<p>An HR helpdesk ticket has been assigned to you. Open the HR Helpdesk page to read it.</p>"); } catch (RuntimeException ignored) { }
        }
        return view(done, c);
    }

    /** Tells the other side there is something new. The email never carries the ticket's text; it only points to the Helpdesk page. A mail failure never fails the reply. */
    private void notifyAfterReply(HrContext.Ctx c, HrHelpdeskTicket t, boolean fromEmployee) {
        if (email == null) return;
        try {
            String to; String name = "";
            if (fromEmployee) { tellHr(c, t, "A reply on an HR helpdesk ticket"); return; }
            else { HrEmployee e = mongo.findOne(Query.query(org(t.getOrganizationId()).and("_id").is(t.getRaisedById())), HrEmployee.class); if (e == null) return; to = e.getWorkEmail(); name = e.getFirstName(); }
            if (to == null || to.isBlank() || to.equalsIgnoreCase(c.email())) return;
            email.sendHtmlEmailForWorkspace(t.getOrganizationId(), to, name, fromEmployee ? "A reply on an HR helpdesk ticket" : "HR replied to your helpdesk ticket", "<p>There is a new message on an HR helpdesk ticket. Open the HR Helpdesk page to read it.</p>");
        } catch (RuntimeException ignored) { }
    }

    /** Tells the person looking after the ticket, or the HR contacts when nobody is, that something is waiting. Never the sender; never the ticket text. */
    private void tellHr(HrContext.Ctx c, HrHelpdeskTicket t, String subject) {
        if (email == null) return;
        try {
            List<String> to = t.getAssigneeEmail() != null ? List.of(t.getAssigneeEmail()) : context.hrContacts(t.getOrganizationId());
            for (String x : to) {
                if (x.equalsIgnoreCase(c.email())) continue;
                try { email.sendHtmlEmailForWorkspace(t.getOrganizationId(), x, "", subject, "<p>There is something waiting on the HR helpdesk. Open the HR Helpdesk page to read it.</p>"); } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }
    }

    /** Response targets in hours by category. Only HR administrators; a missing category has no target. */
    public Map<String, Object> sla(HrContext.Ctx c) {
        c.requireAdmin();
        HrHelpdeskSla s = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), HrHelpdeskSla.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("hoursByCategory", s == null ? Map.of() : s.getHoursByCategory()); m.put("categories", new TreeSet<>(CATEGORIES));
        return m;
    }

    public Map<String, Object> saveSla(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        Object raw = b.get("hoursByCategory");
        if (!(raw instanceof Map<?, ?> in)) throw HrException.invalid("INVALID_SLA", "Send the hours for each category.");
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> en : in.entrySet()) {
            String cat = String.valueOf(en.getKey());
            if (!CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "The category is one of " + new TreeSet<>(CATEGORIES) + ".");
            if (en.getValue() == null || String.valueOf(en.getValue()).isBlank()) continue;
            int h;
            try { h = Integer.parseInt(String.valueOf(en.getValue()).trim()); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_HOURS", "Hours must be a whole number from 1 to 720."); }
            if (h < 1 || h > 720) throw HrException.invalid("INVALID_HOURS", "Hours must be a whole number from 1 to 720.");
            out.put(cat, h);
        }
        HrHelpdeskSla s = new HrHelpdeskSla(); s.setId(c.org()); s.setHoursByCategory(out);
        mongo.save(s);
        return sla(c);
    }

    /** Either side adds a file to an open ticket. Up to 5 per ticket, same allow-list and size limit as employee documents. */
    public Map<String, Object> attach(HrContext.Ctx c, String id, org.springframework.web.multipart.MultipartFile file) {
        HrHelpdeskTicket t = load(c, id);
        if ("CLOSED".equals(t.getStatus())) throw HrException.conflict("CLOSED", "This ticket is closed. Raise a new one.");
        if (t.getAttachments().size() >= MAX_ATTACHMENTS) throw HrException.conflict("TOO_MANY", "A ticket can carry at most " + MAX_ATTACHMENTS + " files.");
        HrDocuments.Stored st = files.storeFile(file);
        HrHelpdeskTicket.Attachment a = new HrHelpdeskTicket.Attachment();
        a.setId(UUID.randomUUID().toString()); a.setBy(c.email()); a.setFromHr(!t.getRaisedById().equals(c.employeeId())); a.setName(st.original()); a.setContentType(st.type()); a.setSize(file.getSize()); a.setStoredName(st.stored()); a.setAt(Instant.now());
        // the count is part of the condition, so two simultaneous uploads can't push the ticket past the limit
        boolean mine = t.getRaisedById().equals(c.employeeId());
        Update u = new Update().push("attachments", a).set("updatedAt", Instant.now());
        if (mine) u.set("status", "OPEN");   // the asker answered what HR was waiting for
        HrHelpdeskTicket done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED").and("attachments." + (MAX_ATTACHMENTS - 1)).exists(false)), u, FindAndModifyOptions.options().returnNew(true), HrHelpdeskTicket.class);
        if (done == null) { files.discard(st.stored()); throw HrException.conflict("TOO_MANY", "This ticket is closed or already carries " + MAX_ATTACHMENTS + " files."); }
        if (mine) tellHr(c, done, "A file was added to an HR helpdesk ticket");
        return view(done, c);
    }

    public record Download(String name, String contentType, long size, java.io.InputStream stream) {}

    public Download download(HrContext.Ctx c, String id, String attachmentId) {
        HrHelpdeskTicket t = load(c, id);
        HrHelpdeskTicket.Attachment a = t.getAttachments().stream().filter(x -> x.getId().equals(attachmentId)).findFirst().orElseThrow(() -> HrException.notFound("file"));
        try { return new Download(a.getName(), a.getContentType(), a.getSize(), storage.openStream(a.getStoredName())); }
        catch (java.io.IOException ex) { throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found."); }
    }
}
