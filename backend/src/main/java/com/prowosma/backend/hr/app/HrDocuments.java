package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrDocument;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrEvent;
import com.prowosma.backend.service.FileStorageService;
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
        m.put("expiresOn", d.getExpiresOn()); m.put("uploadedBy", d.getUploadedBy()); m.put("uploadedAt", d.getUploadedAt() == null ? null : d.getUploadedAt().toString());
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

    public Map<String, Object> upload(HrContext.Ctx c, String employeeId, MultipartFile file, String category, String title, String expiresOn) {
        c.requireAdmin();
        String exp = expiry(expiresOn);
        HrEmployee e = employee(c, employeeId);
        if (file == null || file.isEmpty()) throw HrException.invalid("NO_FILE", "Choose a file to upload.");
        if (file.getSize() > MAX_BYTES) throw HrException.invalid("TOO_LARGE", "Files can be at most 10 MB.");
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace("\\", "/");
        original = original.substring(original.lastIndexOf('/') + 1).trim();
        String ext = original.contains(".") ? original.substring(original.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String type = TYPES.get(ext);
        if (type == null || original.length() > 200) throw HrException.invalid("FILE_TYPE", "Upload a PDF, Word document, text file, PNG or JPEG (file name up to 200 characters).");
        String cat = category == null ? "OTHER" : category;
        if (!CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "Choose a category: " + new TreeSet<>(CATEGORIES) + ".");
        String t = title == null || title.isBlank() ? original : title.trim();
        if (t.length() > 150 || t.chars().anyMatch(Character::isISOControl)) throw HrException.invalid("INVALID_TITLE", "The title can be at most 150 characters.");
        String stored;
        try { stored = storage.store(file); }
        catch (IOException ex) { throw HrException.invalid("UPLOAD_REFUSED", ex.getMessage() == null ? "The file couldn't be stored." : ex.getMessage()); }
        HrDocument d = new HrDocument();
        d.setOrganizationId(c.org()); d.setEmployeeId(e.getId()); d.setCategory(cat); d.setTitle(t); d.setStoredName(stored); d.setOriginalName(original); d.setContentType(type);
        d.setExpiresOn(exp); d.setSize(file.getSize()); d.setUploadedBy(c.email()); d.setUploadedAt(Instant.now());
        try { mongo.insert(d); }
        catch (RuntimeException ex) { try { storage.delete(stored); } catch (IOException ignored) { /* nothing more to do */ } throw ex; }
        event(c, e.getId(), "DOCUMENT_ADDED", t);
        return view(d);
    }

    public Download download(HrContext.Ctx c, String id) {
        HrDocument d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        if (d == null) throw HrException.notFound("document");
        mayRead(c, employee(c, d.getEmployeeId()));
        try { return new Download(d.getOriginalName(), d.getContentType(), d.getSize(), storage.openStream(d.getStoredName())); }
        catch (IOException ex) { log.warn("hr document {} could not be read: {}", id, ex.getClass().getSimpleName()); throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found. Ask HR to upload it again."); }
    }

    public void remove(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrDocument d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        if (d == null) throw HrException.notFound("document");
        mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrDocument.class);
        try { storage.delete(d.getStoredName()); } catch (IOException ex) { log.warn("hr document file {} could not be deleted: {}", id, ex.getClass().getSimpleName()); }
        event(c, d.getEmployeeId(), "DOCUMENT_REMOVED", d.getTitle());
    }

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
