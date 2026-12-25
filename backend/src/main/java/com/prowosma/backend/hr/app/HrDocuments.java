package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrDocument;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrEvent;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.service.FileStorageService;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Update;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Employee documents. Files go through the platform's file storage (local disk or S3, with its malware scan and extension denylist), but are served only
 * through here: HR and the employee themselves, by document id scoped to the workspace. The client never supplies or sees the stored file name.
 */
@Service
public class HrDocuments {
    private static final Logger log = LoggerFactory.getLogger(HrDocuments.class);
    static final long MAX_BYTES = 10L * 1024 * 1024;
    static final Set<String> CATEGORIES = Set.of("CONTRACT", "OFFER_LETTER", "ID_PROOF", "CERTIFICATE", "OTHER");
    /** Extension → the content type we serve it as. We never trust the type the client claims. */
    static final Map<String, String> TYPES = Map.of("pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg", "txt", "text/plain",
            "doc", "application/msword", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final MongoTemplate mongo;
    private final FileStorageService storage;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private EmailService email;
    static final Set<String> OWN_CATEGORIES = Set.of("ID_PROOF", "CERTIFICATE", "OTHER");
    static final int MAX_OWN_UPLOADS = 30;
    static final int REMINDER_GAP_DAYS = 14;

    public HrDocuments(MongoTemplate mongo, FileStorageService storage) { this.mongo = mongo; this.storage = storage; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    public record Download(String name, String contentType, long size, InputStream stream) {}

    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private void mayRead(HrContext.Ctx c, HrEmployee e) { if (!c.admin() && !e.getId().equals(c.employeeId())) throw HrException.notFound("employee"); }

    private Map<String, Object> view(HrDocument d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId()); m.put("category", d.getCategory()); m.put("title", d.getTitle()); m.put("fileName", d.getOriginalName()); m.put("size", d.getSize());
        m.put("expiresOn", d.getExpiresOn()); m.put("version", d.getVersion()); m.put("earlierVersions", d.getHistory() == null ? 0 : d.getHistory().size()); m.put("source", d.getSource() == null ? "HR" : d.getSource()); m.put("verified", d.getVerified() == null || d.getVerified()); m.put("uploadedBy", d.getUploadedBy()); m.put("uploadedAt", d.getUploadedAt() == null ? null : d.getUploadedAt().toString());
        return m;
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String employeeId) {
        mayRead(c, employee(c, employeeId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDocument d : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by(Sort.Direction.DESC, "uploadedAt")), HrDocument.class)) out.add(view(d));
        return out;
    }

    public Map<String, Object> upload(HrContext.Ctx c, String employeeId, MultipartFile file, String category, String title) { return upload(c, employeeId, file, category, title, null); }

    private static String expiry(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return LocalDate.parse(raw.trim()).toString(); }
        catch (java.time.format.DateTimeParseException ex) { throw HrException.invalid("INVALID_EXPIRY", "Enter the expiry date as year-month-day, for example 2027-03-31."); }
    }

    private record Stored(String original, String type, String stored) {}

    /** Checks the file (size, name, type allow-list) and writes it to storage. */
    private Stored storeFile(MultipartFile file) {
        if (file == null || file.isEmpty()) throw HrException.invalid("NO_FILE", "Choose a file to upload.");
        if (file.getSize() > MAX_BYTES) throw HrException.invalid("TOO_LARGE", "Files can be at most 10 MB.");
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace("\\", "/");
        original = original.substring(original.lastIndexOf('/') + 1).trim();
        String ext = original.contains(".") ? original.substring(original.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String type = TYPES.get(ext);
        if (type == null || original.length() > 200) throw HrException.invalid("FILE_TYPE", "Upload a PDF, Word document, text file, PNG or JPEG (file name up to 200 characters).");
        try { return new Stored(original, type, storage.store(file)); }
        catch (IOException ex) { throw HrException.invalid("UPLOAD_REFUSED", ex.getMessage() == null ? "The file couldn't be stored." : ex.getMessage()); }
    }

    private void discard(String stored) { try { storage.delete(stored); } catch (IOException ignored) { /* nothing more to do */ } }

    private String checkedTitle(String title, String original) {
        String t = title == null || title.isBlank() ? original : title.trim();
        if (t.length() > 150 || t.chars().anyMatch(Character::isISOControl)) throw HrException.invalid("INVALID_TITLE", "The title can be at most 150 characters.");
        return t;
    }

    public Map<String, Object> upload(HrContext.Ctx c, String employeeId, MultipartFile file, String category, String title, String expiresOn) {
        c.requireAdmin();
        String exp = expiry(expiresOn);
        HrEmployee e = employee(c, employeeId);
        String cat = category == null ? "OTHER" : category;
        if (!CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "Choose a category: " + new TreeSet<>(CATEGORIES) + ".");
        return save(c, e, file, cat, title, exp, "HR");
    }

    /** A person adds a paper to their own record (ID proof, certificate, other). It shows as not yet verified until HR checks it; contracts and offer letters are HR's to add. */
    public Map<String, Object> uploadOwn(HrContext.Ctx c, MultipartFile file, String category, String title, String expiresOn) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        HrEmployee e = employee(c, c.employeeId());
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This record is closed.");
        String cat = category == null ? "OTHER" : category;
        if (!OWN_CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "You can add an ID proof, a certificate or another document. Contracts and offer letters are added by HR.");
        if (mongo.count(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("source").is("EMPLOYEE")), HrDocument.class) >= MAX_OWN_UPLOADS) throw HrException.conflict("TOO_MANY", "You can add at most " + MAX_OWN_UPLOADS + " documents yourself. Ask HR to remove old ones.");
        return save(c, e, file, cat, title, expiry(expiresOn), "EMPLOYEE");
    }

    private Map<String, Object> save(HrContext.Ctx c, HrEmployee e, MultipartFile file, String cat, String title, String exp, String source) {
        Stored st = storeFile(file);
        String t;
        try { t = checkedTitle(title, st.original()); } catch (RuntimeException ex) { discard(st.stored()); throw ex; }
        HrDocument d = new HrDocument();
        d.setOrganizationId(c.org()); d.setEmployeeId(e.getId()); d.setCategory(cat); d.setTitle(t); d.setStoredName(st.stored()); d.setOriginalName(st.original()); d.setContentType(st.type());
        d.setExpiresOn(exp); d.setSize(file.getSize()); d.setUploadedBy(c.email()); d.setUploadedAt(Instant.now());
        d.setSource(source); d.setVerified("HR".equals(source)); if ("HR".equals(source)) { d.setVerifiedBy(c.email()); d.setVerifiedAt(Instant.now()); }
        try { mongo.insert(d); }
        catch (RuntimeException ex) { discard(st.stored()); throw ex; }
        event(c, e.getId(), "EMPLOYEE".equals(source) ? "DOCUMENT_ADDED_BY_EMPLOYEE" : "DOCUMENT_ADDED", t);
        return view(d);
    }

    private HrDocument doc(HrContext.Ctx c, String id) {
        HrDocument d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        if (d == null) throw HrException.notFound("document");
        return d;
    }

    /** HR replaces the file with a new version. The earlier file stays in the history. Two people replacing at once: one wins, the other is told to look again. */
    public Map<String, Object> newVersion(HrContext.Ctx c, String id, MultipartFile file) {
        c.requireAdmin();
        HrDocument d = doc(c, id);
        Stored st = storeFile(file);
        HrDocument.Version old = new HrDocument.Version();
        old.setVersion(d.getVersion()); old.setStoredName(d.getStoredName()); old.setOriginalName(d.getOriginalName()); old.setContentType(d.getContentType()); old.setSize(d.getSize()); old.setUploadedBy(d.getUploadedBy()); old.setUploadedAt(d.getUploadedAt());
        HrDocument won;
        try {
            won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("version").is(d.getVersion())),
                    new Update().push("history", old).set("version", d.getVersion() + 1).set("storedName", st.stored()).set("originalName", st.original()).set("contentType", st.type()).set("size", file.getSize()).set("uploadedBy", c.email()).set("uploadedAt", Instant.now()),
                    FindAndModifyOptions.options().returnNew(true), HrDocument.class);
        } catch (RuntimeException ex) { discard(st.stored()); throw ex; }
        if (won == null) { discard(st.stored()); throw HrException.conflict("CHANGED", "Someone else just changed this document. Look at it again and retry."); }
        event(c, won.getEmployeeId(), "DOCUMENT_NEW_VERSION", won.getTitle() + " v" + won.getVersion());
        return view(won);
    }

    /** Every version, newest first. The person and HR may read them. */
    public List<Map<String, Object>> versions(HrContext.Ctx c, String id) {
        HrDocument d = doc(c, id);
        mayRead(c, employee(c, d.getEmployeeId()));
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(versionRow(d.getVersion(), d.getOriginalName(), d.getSize(), d.getUploadedBy(), d.getUploadedAt(), true));
        List<HrDocument.Version> h = d.getHistory() == null ? List.of() : d.getHistory();
        for (int i = h.size() - 1; i >= 0; i--) out.add(versionRow(h.get(i).getVersion(), h.get(i).getOriginalName(), h.get(i).getSize(), h.get(i).getUploadedBy(), h.get(i).getUploadedAt(), false));
        return out;
    }

    private static Map<String, Object> versionRow(int v, String name, long size, String by, Instant at, boolean current) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", v); m.put("fileName", name); m.put("size", size); m.put("uploadedBy", by); m.put("uploadedAt", at == null ? null : at.toString()); m.put("current", current);
        return m;
    }

    /** HR confirms they have checked a document the employee added. */
    public Map<String, Object> verify(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrDocument d = doc(c, id);
        if (c.employeeId() != null && c.employeeId().equals(d.getEmployeeId())) throw HrException.forbidden("You can't verify your own document.");
        HrDocument won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("verified").is(false)), new Update().set("verified", true).set("verifiedBy", c.email()).set("verifiedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrDocument.class);
        if (won == null) return view(d);
        event(c, d.getEmployeeId(), "DOCUMENT_VERIFIED", d.getTitle());
        return view(won);
    }

    public Download download(HrContext.Ctx c, String id) { return download(c, id, null); }

    public Download download(HrContext.Ctx c, String id, Integer version) {
        HrDocument d = doc(c, id);
        mayRead(c, employee(c, d.getEmployeeId()));
        String stored = d.getStoredName(), name = d.getOriginalName(), type = d.getContentType(); long size = d.getSize();
        if (version != null && version != d.getVersion()) {
            HrDocument.Version v = (d.getHistory() == null ? List.<HrDocument.Version>of() : d.getHistory()).stream().filter(x -> x.getVersion() == version).findFirst().orElseThrow(() -> HrException.notFound("version"));
            stored = v.getStoredName(); name = v.getOriginalName(); type = v.getContentType(); size = v.getSize();
        }
        try { return new Download(name, type, size, storage.openStream(stored)); }
        catch (IOException ex) { log.warn("hr document {} could not be read: {}", id, ex.getClass().getSimpleName()); throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found. Ask HR to upload it again."); }
    }

    /** HR removes any document. A person can take back a document they added themselves until HR has verified it. Every version's file goes with it. */
    public void remove(HrContext.Ctx c, String id) {
        HrDocument d = doc(c, id);
        boolean own = c.employeeId() != null && c.employeeId().equals(d.getEmployeeId()) && "EMPLOYEE".equals(d.getSource()) && Boolean.FALSE.equals(d.getVerified());
        if (!c.admin() && !own) { if (c.employeeId() != null && c.employeeId().equals(d.getEmployeeId())) throw HrException.forbidden("Only HR can remove this document."); throw HrException.notFound("document"); }
        mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        List<String> files = new ArrayList<>(); files.add(d.getStoredName());
        if (d.getHistory() != null) for (HrDocument.Version v : d.getHistory()) files.add(v.getStoredName());
        for (String f : files) { try { storage.delete(f); } catch (IOException ex) { log.warn("hr document file {} could not be deleted: {}", id, ex.getClass().getSimpleName()); } }
        event(c, d.getEmployeeId(), "DOCUMENT_REMOVED", d.getTitle());
    }

    /**
     * Emails each person whose documents have expired or expire within {@code days} days (1 to 365), at most once per 14 days per document. HR runs it; nothing is sent on a schedule.
     * A document is claimed with a conditional update before its mail goes out, so two HR people pressing the button together send one mail; if the mail could not be handed off the claim is undone.
     */
    public Map<String, Object> sendExpiryReminders(HrContext.Ctx c, int days) {
        c.requireAdmin();
        if (days < 1 || days > 365) throw HrException.invalid("INVALID_DAYS", "Choose between 1 and 365 days.");
        if (email == null) throw HrException.conflict("EMAIL_UNAVAILABLE", "Email isn't set up for this workspace.");
        LocalDate today = LocalDate.now();
        String limit = today.plusDays(days).toString(), cutoff = today.minusDays(REMINDER_GAP_DAYS - 1L).toString(), todayText = today.toString();
        int sent = 0, failed = 0, recent = 0, noEmail = 0;
        for (HrDocument d : mongo.find(Query.query(org(c.org()).and("expiresOn").ne(null).lte(limit)).with(Sort.by(Sort.Direction.ASC, "expiresOn")).limit(500), HrDocument.class)) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(d.getEmployeeId())), HrEmployee.class);
            if (e == null || "TERMINATED".equals(e.getStatus())) continue;
            if (e.getWorkEmail() == null || e.getWorkEmail().isBlank()) { noEmail++; continue; }
            HrDocument claimed = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(d.getId()).orOperator(Criteria.where("lastReminderOn").is(null), Criteria.where("lastReminderOn").lt(cutoff))),
                    new Update().set("lastReminderOn", todayText), FindAndModifyOptions.options().returnNew(false), HrDocument.class);
            if (claimed == null) { recent++; continue; }
            boolean expired = d.getExpiresOn().compareTo(todayText) < 0;
            String subject = (expired ? "Document expired: " : "Document expiring soon: ") + d.getTitle();
            String html = "<p>Hello " + esc(e.getFirstName()) + ",</p><p>Your document <b>" + esc(d.getTitle()) + "</b> " + (expired ? "expired on " : "expires on ") + esc(d.getExpiresOn()) + ". Please upload a current copy in My HR, or contact HR.</p>";
            boolean ok;
            try { ok = email.sendHtmlEmailForWorkspace(c.org(), e.getWorkEmail(), e.getFirstName(), subject, html); } catch (RuntimeException ex) { ok = false; }
            if (ok) sent++;
            else {
                failed++;
                Update undo = claimed.getLastReminderOn() == null ? new Update().unset("lastReminderOn") : new Update().set("lastReminderOn", claimed.getLastReminderOn());
                mongo.updateFirst(Query.query(org(c.org()).and("_id").is(d.getId()).and("lastReminderOn").is(todayText)), undo, HrDocument.class);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sent", sent); out.put("failed", failed); out.put("skippedRecentlyReminded", recent); out.put("skippedNoEmail", noEmail);
        return out;
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /** Sets or clears the expiry date of a document (blank clears it). */
    public Map<String, Object> setExpiry(HrContext.Ctx c, String id, String expiresOn) {
        c.requireAdmin();
        HrDocument d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        if (d == null) throw HrException.notFound("document");
        d.setExpiresOn(expiry(expiresOn));
        mongo.save(d);
        event(c, d.getEmployeeId(), "DOCUMENT_EXPIRY_SET", d.getTitle() + (d.getExpiresOn() == null ? " (cleared)" : " → " + d.getExpiresOn()));
        return view(d);
    }

    /** Documents already expired or expiring within {@code days} days (1 to 365), soonest first. People who have left are not listed. HR only. */
    public List<Map<String, Object>> expiring(HrContext.Ctx c, int days) {
        c.requireAdmin();
        if (days < 1 || days > 365) throw HrException.invalid("INVALID_DAYS", "Choose between 1 and 365 days.");
        LocalDate today = LocalDate.now();
        String limit = today.plusDays(days).toString();
        Map<String, HrEmployee> people = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDocument d : mongo.find(Query.query(org(c.org()).and("expiresOn").ne(null).lte(limit)).with(Sort.by(Sort.Direction.ASC, "expiresOn")), HrDocument.class)) {
            HrEmployee e = people.computeIfAbsent(d.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class));
            if (e == null || "TERMINATED".equals(e.getStatus())) continue;
            Map<String, Object> m = view(d);
            m.put("employeeId", e.getId()); m.put("employeeName", e.getFirstName() + " " + e.getLastName());
            m.put("daysLeft", java.time.temporal.ChronoUnit.DAYS.between(today, LocalDate.parse(d.getExpiresOn())));
            out.add(m);
        }
        return out;
    }

    private void event(HrContext.Ctx c, String employeeId, String type, String title) {
        HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(employeeId); v.setType(type); v.setEffectiveDate(LocalDate.now().toString()); v.setToValue(title); v.setBy(c.email()); v.setAt(Instant.now());
        mongo.insert(v);
    }
}
