package com.prowosma.backend.files;

import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Approvals and acceptances on a file. Someone who can edit the file asks named workspace members to approve it, or to formally accept it; each person answers once, and the
 * record keeps who, when, what they said and exactly which version (by checksum). Adding a new version closes any open request as superseded, so an approval never silently
 * covers different content. The person who asks can't be one of the people asked. This is an internal record of agreement: it is not a qualified electronic signature
 * and has not had legal review.
 */
@Service
public class FileApprovals {
    private final MongoTemplate mongo; private final FilesService files; private final TeamMemberRepository members; private final WorkspaceRepository workspaces;
    public FileApprovals(MongoTemplate mongo, FilesService files, TeamMemberRepository members, WorkspaceRepository workspaces) { this.mongo = mongo; this.files = files; this.members = members; this.workspaces = workspaces; }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    private boolean isMember(String org, String email) {
        if (!members.findAllByEmailAndOrganizationId(email, org).isEmpty()) return true;
        return workspaces.findById(org).map(w -> email.equalsIgnoreCase(w.getOwnerEmail())).orElse(false);
    }

    static String statement(FileApproval a) { return "I have read version " + a.getVersionNumber() + " of \"" + a.getFileName() + "\" (checksum " + a.getSha256().substring(0, 12) + ") and I accept it."; }

    public Map<String, Object> request(OpsContext.Ctx c, String fileId, Map<String, Object> b) {
        FileItem it = files.requireItem(c, fileId, 2);
        String kind = str(b.get("kind")).toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVAL", "ACCEPTANCE").contains(kind)) throw OpsException.invalid("INVALID_KIND", "Ask for an APPROVAL or an ACCEPTANCE.");
        FileItem.Ver v = b.get("version") == null ? it.current() : it.getVersions().stream().filter(x -> String.valueOf(x.getNumber()).equals(str(b.get("version")))).findFirst().orElseThrow(() -> OpsException.notFound("version"));
        if (v != it.current()) throw OpsException.conflict("NOT_CURRENT", "Only the latest version can be sent for " + (kind.equals("APPROVAL") ? "approval" : "acceptance") + ".");
        String title = str(b.get("title")), msg = str(b.get("message"));
        if (title.isEmpty()) title = kind.equals("APPROVAL") ? "Please approve " + it.getName() : "Please accept " + it.getName();
        if (title.length() > 150 || msg.length() > 2000) throw OpsException.invalid("TOO_LONG", "The title is at most 150 characters and the message 2,000.");
        String due = str(b.get("dueOn")); if (!due.isEmpty()) { try { if (LocalDate.parse(due).isBefore(LocalDate.now())) throw OpsException.invalid("INVALID_DATE", "The due date is in the past."); } catch (java.time.format.DateTimeParseException e) { throw OpsException.invalid("INVALID_DATE", "The due date must be a date (year-month-day)."); } }
        LinkedHashSet<String> emails = new LinkedHashSet<>(); if (b.get("emails") instanceof Collection<?> col) for (Object o : col) { String e = str(o).toLowerCase(Locale.ROOT); if (!e.isEmpty()) emails.add(e); }
        if (emails.isEmpty() || emails.size() > 20) throw OpsException.invalid("INVALID_PEOPLE", "Choose between 1 and 20 people.");
        for (String e : emails) {
            if (e.equalsIgnoreCase(c.email())) throw OpsException.invalid("SELF_NOT_ALLOWED", "You can't ask yourself. Ask someone else.");
            if (!isMember(c.org(), e)) throw OpsException.invalid("NOT_A_MEMBER", e + " isn't a member of this workspace.");
        }
        if (mongo.exists(Query.query(org(c).and("fileId").is(fileId).and("kind").is(kind).and("status").is("OPEN")), FileApproval.class)) throw OpsException.conflict("ALREADY_OPEN", "There is already an open request of this kind for this file. Cancel it first.");
        FileApproval a = new FileApproval(); a.setId(UUID.randomUUID().toString()); a.setOrganizationId(c.org()); a.setFileId(fileId); a.setFileName(it.getName()); a.setVersionNumber(v.getNumber()); a.setSha256(v.getSha256()); a.setKind(kind); a.setTitle(title); a.setMessage(msg.isEmpty() ? null : msg); a.setDueOn(due.isEmpty() ? null : due); a.setRequestedBy(c.email()); a.setRequestedAt(Instant.now());
        for (String e : emails) { FileApproval.Resp r = new FileApproval.Resp(); r.setEmail(e); a.getResponders().add(r); }
        mongo.insert(a); FileAudit.log(mongo, c, fileId, kind + "_REQUESTED", "v" + v.getNumber() + " to " + String.join(", ", emails));
        return view(c, a, true);
    }

    public Map<String, Object> respond(OpsContext.Ctx c, String id, Map<String, Object> b) {
        FileApproval a = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileApproval.class);
        if (a == null || a.getResponders().stream().noneMatch(r -> r.getEmail().equalsIgnoreCase(c.email()))) throw OpsException.notFound("request");
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(a.getFileId())), FileItem.class);
        if (it == null || !files.canView(c, it)) throw OpsException.notFound("request");
        if (!"OPEN".equals(a.getStatus())) throw OpsException.conflict("CLOSED", "This request is " + a.getStatus().toLowerCase(Locale.ROOT) + ".");
        FileItem.Ver cur = it.current(); if (cur == null || !a.getSha256().equals(cur.getSha256()) || cur.getNumber() != a.getVersionNumber()) throw OpsException.conflict("OUT_OF_DATE", "The file has changed since this was requested.");
        String d = str(b.get("decision")).toUpperCase(Locale.ROOT), comment = str(b.get("comment"));
        Set<String> ok = a.getKind().equals("APPROVAL") ? Set.of("APPROVED", "REJECTED") : Set.of("ACCEPTED", "DECLINED");
        if (!ok.contains(d)) throw OpsException.invalid("INVALID_DECISION", "Answer " + String.join(" or ", new TreeSet<>(ok)) + ".");
        if (comment.length() > 1000) throw OpsException.invalid("TOO_LONG", "A comment is at most 1,000 characters.");
        if ((d.equals("REJECTED") || d.equals("DECLINED")) && comment.length() < 5) throw OpsException.invalid("COMMENT_REQUIRED", "Say why (at least 5 characters).");
        String typed = str(b.get("typedName"));
        if (d.equals("ACCEPTED")) {
            if (!Boolean.TRUE.equals(b.get("confirm"))) throw OpsException.invalid("CONFIRM_REQUIRED", "Confirm that you have read this version and accept it.");
            if (typed.length() < 2 || typed.length() > 100) throw OpsException.invalid("NAME_REQUIRED", "Type your full name.");
        }
        int idx = -1; for (int i = 0; i < a.getResponders().size(); i++) if (a.getResponders().get(i).getEmail().equalsIgnoreCase(c.email())) idx = i;
        String p = "responders." + idx + ".";
        Update u = new Update().set(p + "decision", d).set(p + "at", Instant.now()); if (!comment.isEmpty()) u.set(p + "comment", comment); if (d.equals("ACCEPTED")) { u.set(p + "typedName", typed).set(p + "statement", statement(a)); }
        FileApproval n = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").is("OPEN").and(p + "decision").is("PENDING")), u, FindAndModifyOptions.options().returnNew(true), FileApproval.class);
        if (n == null) throw OpsException.conflict("ALREADY_ANSWERED", "You have already answered, or the request was just closed.");
        String status = "OPEN";
        if (n.getResponders().stream().anyMatch(r -> r.getDecision().equals("REJECTED") || r.getDecision().equals("DECLINED"))) status = n.getKind().equals("APPROVAL") ? "REJECTED" : "DECLINED";
        else if (n.getResponders().stream().allMatch(r -> r.getDecision().equals("APPROVED") || r.getDecision().equals("ACCEPTED"))) status = n.getKind().equals("APPROVAL") ? "APPROVED" : "ACCEPTED";
        if (!status.equals("OPEN")) { mongo.updateFirst(Query.query(org(c).and("_id").is(id).and("status").is("OPEN")), new Update().set("status", status).set("closedAt", Instant.now()), FileApproval.class); n.setStatus(status); n.setClosedAt(Instant.now()); }
        FileAudit.log(mongo, c, a.getFileId(), "REQUEST_" + d, a.getKind() + " v" + a.getVersionNumber() + (status.equals("OPEN") ? "" : " now " + status));
        return view(c, n, true);
    }

    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        FileApproval a = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileApproval.class);
        if (a == null || !(c.manager() || a.getRequestedBy().equalsIgnoreCase(c.email()))) throw OpsException.notFound("request");
        FileApproval n = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").is("OPEN")), new Update().set("status", "CANCELLED").set("closedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), FileApproval.class);
        if (n == null) throw OpsException.conflict("CLOSED", "This request is already " + a.getStatus().toLowerCase(Locale.ROOT) + ".");
        FileAudit.log(mongo, c, a.getFileId(), "REQUEST_CANCELLED", a.getKind() + " v" + a.getVersionNumber());
        return view(c, n, true);
    }

    /** Requests on a file. The people involved and managers see everything; other people who can open the file see only the outcome. */
    public List<Map<String, Object>> forFile(OpsContext.Ctx c, String fileId) {
        FileItem it = files.requireItem(c, fileId, 1); FileItem.Ver cur = it.current(); List<Map<String, Object>> out = new ArrayList<>();
        for (FileApproval a : mongo.find(Query.query(org(c).and("fileId").is(fileId)).with(Sort.by(Sort.Direction.DESC, "requestedAt")).limit(100), FileApproval.class)) {
            boolean involved = c.manager() || a.getRequestedBy().equalsIgnoreCase(c.email()) || a.getResponders().stream().anyMatch(r -> r.getEmail().equalsIgnoreCase(c.email()));
            Map<String, Object> m = view(c, a, involved); m.put("matchesCurrentVersion", cur != null && cur.getNumber() == a.getVersionNumber() && a.getSha256().equals(cur.getSha256())); out.add(m);
        }
        return out;
    }

    /** Open requests waiting for me, on files I can still open. */
    public List<Map<String, Object>> mine(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>(); Map<String, FileItem> cache = new HashMap<>();
        for (FileApproval a : mongo.find(Query.query(org(c).and("status").is("OPEN").and("responders").elemMatch(Criteria.where("email").is(c.email()).and("decision").is("PENDING"))).with(Sort.by("requestedAt")).limit(200), FileApproval.class)) {
            FileItem it = cache.computeIfAbsent(a.getFileId(), k -> mongo.findOne(Query.query(org(c).and("_id").is(k)), FileItem.class));
            if (it != null && files.canView(c, it)) out.add(view(c, a, true));
        }
        return out;
    }

    private Map<String, Object> view(OpsContext.Ctx c, FileApproval a, boolean full) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", a.getId()); m.put("fileId", a.getFileId()); m.put("fileName", a.getFileName()); m.put("kind", a.getKind()); m.put("title", a.getTitle()); m.put("status", a.getStatus()); m.put("version", a.getVersionNumber()); m.put("requestedAt", a.getRequestedAt()); m.put("closedAt", a.getClosedAt());
        if (!full) return m;
        m.put("message", a.getMessage()); m.put("dueOn", a.getDueOn()); m.put("requestedBy", a.getRequestedBy()); m.put("sha256", a.getSha256());
        boolean mine = a.getResponders().stream().anyMatch(r -> r.getEmail().equalsIgnoreCase(c.email()) && "PENDING".equals(r.getDecision()));
        m.put("canRespond", mine && "OPEN".equals(a.getStatus())); if (a.getKind().equals("ACCEPTANCE")) m.put("statement", statement(a));
        List<Map<String, Object>> rs = new ArrayList<>(); for (FileApproval.Resp r : a.getResponders()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("email", r.getEmail()); x.put("decision", r.getDecision()); x.put("at", r.getAt()); x.put("comment", r.getComment()); x.put("typedName", r.getTypedName()); x.put("statement", r.getStatement()); rs.add(x); }
        m.put("responders", rs); return m;
    }
}
