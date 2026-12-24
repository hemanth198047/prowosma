package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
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

    public HrHelpdesk(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> view(HrHelpdeskTicket t, HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("category", t.getCategory()); m.put("subject", t.getSubject()); m.put("status", t.getStatus()); m.put("createdAt", t.getCreatedAt().toString());
        m.put("mine", t.getRaisedById().equals(c.employeeId()));
        if (c.admin() && !t.getRaisedById().equals(c.employeeId())) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(t.getRaisedById())), HrEmployee.class);
            m.put("raisedBy", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        }
        List<Map<String, Object>> msgs = new ArrayList<>();
        for (HrHelpdeskTicket.Message x : t.getMessages()) msgs.add(Map.of("by", x.isFromHr() ? "HR" : "Employee", "fromHr", x.isFromHr(), "text", x.getText(), "at", x.getAt().toString()));
        m.put("messages", msgs);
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
        mongo.insert(t);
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
        HrHelpdeskTicket done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED")),
                new Update().push("messages", m).set("status", mine ? "OPEN" : "ANSWERED").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrHelpdeskTicket.class);
        if (done == null) throw HrException.conflict("CLOSED", "This ticket is closed. Raise a new one.");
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
}
