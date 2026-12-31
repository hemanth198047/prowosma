package com.prowosma.backend.files;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.FileStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The file library: folders with sharing, files with versions, check-out, a recycle bin, retention and legal hold, secret share links and a storage quota.
 * Not built: content (full-text) search and OCR, previews other than images and PDF, co-editing of uploaded files, PDF tools, watermarks, conversion, comparison,
 * antivirus beyond what the shared storage service does, and backups. Permissions are per folder; a file in no folder belongs to its creator.
 */
@Service
public class FilesService {
    public static final String MODULE = "files";
    private static final int MAX_VERSIONS = 200;
    private static final Pattern NAME_BAD = Pattern.compile("[/\\\\\\p{Cntrl}]");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> INLINE_OK = Set.of("image/png", "image/jpeg", "image/gif", "image/webp", "application/pdf");

    private final MongoTemplate mongo;
    private final FileStorageService storage;
    private final PasswordEncoder encoder;
    @Value("${app.files.quota-mb:5120}") private long quotaMb;
    @Value("${app.files.trash-days:30}") private int trashDays;

    public FilesService(MongoTemplate mongo, FileStorageService storage, PasswordEncoder encoder) { this.mongo = mongo; this.storage = storage; this.encoder = encoder; }

    public record Download(String name, String contentType, long size, InputStream stream, boolean inline) {}

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String name(String raw, String what) {
        String n = str(raw);
        if (n.isEmpty() || n.length() > 150 || NAME_BAD.matcher(n).find() || n.equals(".") || n.equals("..")) throw OpsException.invalid("INVALID_NAME", what + " name must be 1 to 150 characters without slashes.");
        return n;
    }

    // ───────────── access ─────────────
    /** 0 none, 1 view, 2 edit. */
    private int level(OpsContext.Ctx c, FileFolder f, Map<String, FileFolder> cache) {
        if (c.manager()) return 2;
        FileFolder cur = f; int guard = 0;
        while (cur != null && guard++ < 40) {
            if (c.email().equalsIgnoreCase(cur.getOwnerEmail())) return 2;
            String a = cur.getAcl().get(c.email().replace('.', '\u2024'));
            int lv = "EDIT".equals(a) ? 2 : "VIEW".equals(a) ? 1 : 0;
            if ("WORKSPACE".equals(cur.getVisibility())) lv = Math.max(lv, 1);
            if (lv > 0 || !cur.isInherit() || cur.getParentId() == null) return lv;
            String pid = cur.getParentId();
            cur = cache.computeIfAbsent(pid, id -> mongo.findOne(Query.query(org(c).and("_id").is(id)), FileFolder.class));
        }
        return 0;
    }

    private FileFolder folder(OpsContext.Ctx c, String id, Map<String, FileFolder> cache) {
        if (id == null) return null;
        FileFolder f = cache.computeIfAbsent(id, k -> mongo.findOne(Query.query(org(c).and("_id").is(k)), FileFolder.class));
        if (f == null) throw OpsException.notFound("folder");
        return f;
    }

    private int fileLevel(OpsContext.Ctx c, FileItem it, Map<String, FileFolder> cache) {
        if (it.getFolderId() == null) return c.manager() || c.email().equalsIgnoreCase(it.getCreatedBy()) ? 2 : 0;
        FileFolder f = cache.computeIfAbsent(it.getFolderId(), k -> mongo.findOne(Query.query(org(c).and("_id").is(k)), FileFolder.class));
        return f == null || f.isDeleted() && !c.manager() ? 0 : level(c, f, cache);
    }

    private FileItem item(OpsContext.Ctx c, String id, int need, Map<String, FileFolder> cache) {
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileItem.class);
        if (it == null || fileLevel(c, it, cache) < need) throw OpsException.notFound("file");
        return it;
    }

    // ───────────── helpers for the indexing, conversion, backup and approval services (same package) ─────────────
    FileItem requireItem(OpsContext.Ctx c, String id, int need) { FileItem it = item(c, id, need, new HashMap<>()); if (it.isDeleted()) throw OpsException.notFound("file"); return it; }
    Map<String, Object> viewOf(OpsContext.Ctx c, FileItem it) { return fileView(it, fileLevel(c, it, new HashMap<>())); }
    boolean canView(OpsContext.Ctx c, FileItem it) { return !it.isDeleted() && fileLevel(c, it, new HashMap<>()) > 0; }
    long quotaBytes(OpsContext.Ctx c) { long planMb = com.prowosma.backend.config.TenantGate.quota(c.org(), "storageMb"); return (planMb > 0 ? Math.min(quotaMb, planMb) : quotaMb) * 1024 * 1024; }
    FileStorageService storage() { return storage; }

    // ───────────── views ─────────────
    private Map<String, Object> folderView(FileFolder f, int lv) {
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, String> shown = new TreeMap<>(); f.getAcl().forEach((k, v) -> shown.put(k.replace('\u2024', '.'), v));
        m.put("acl", shown);
        m.put("id", f.getId()); m.put("parentId", f.getParentId()); m.put("name", f.getName()); m.put("owner", f.getOwnerEmail()); m.put("visibility", f.getVisibility()); m.put("inherit", f.isInherit()); m.put("projectId", f.getProjectId()); m.put("level", lv == 2 ? "EDIT" : "VIEW");
        return m;
    }

    private Map<String, Object> fileView(FileItem it, int lv) {
        FileItem.Ver v = it.current();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId()); m.put("folderId", it.getFolderId()); m.put("name", it.getName()); m.put("description", it.getDescription()); m.put("category", it.getCategory()); m.put("tags", it.getTags());
        m.put("size", v == null ? 0 : v.getSize()); m.put("contentType", v == null ? null : v.getContentType()); m.put("version", v == null ? 0 : v.getNumber()); m.put("updatedAt", it.getUpdatedAt()); m.put("createdBy", it.getCreatedBy());
        m.put("lockedBy", it.getLockedBy()); m.put("legalHold", it.isLegalHold()); m.put("retainUntil", it.getRetainUntil()); m.put("expiresOn", it.getExpiresOn()); m.put("deleted", it.isDeleted()); m.put("canEdit", lv == 2); m.put("indexStatus", v == null || v.getTextStatus() == null ? "NOT_INDEXED" : v.getTextStatus()); if (it.getConvertedFrom() != null) m.put("convertedFrom", it.getConvertedFrom());
        return m;
    }

    // ───────────── folders ─────────────
    public List<Map<String, Object>> folders(OpsContext.Ctx c, String parentId) {
        Map<String, FileFolder> cache = new HashMap<>();
        if (parentId != null) { FileFolder p = folder(c, parentId, cache); if (level(c, p, cache) < 1) throw OpsException.notFound("folder"); }
        Criteria cr = org(c).and("deleted").is(false);
        cr = parentId == null ? cr.and("parentId").is(null) : cr.and("parentId").is(parentId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (FileFolder f : mongo.find(Query.query(cr).with(Sort.by("name")), FileFolder.class)) { int lv = level(c, f, cache); if (lv > 0) out.add(folderView(f, lv)); }
        return out;
    }

    private void requireFreeName(OpsContext.Ctx c, String parentId, String n, String exceptId) {
        Criteria cr = org(c).and("deleted").is(false).and("parentId").is(parentId).and("name").regex("^" + Pattern.quote(n) + "$", "i");
        if (exceptId != null) cr = cr.and("_id").ne(exceptId);
        if (mongo.exists(Query.query(cr), FileFolder.class)) throw OpsException.conflict("NAME_EXISTS", "A folder with that name is already here.");
    }

    public Map<String, Object> createFolder(OpsContext.Ctx c, String parentId, String rawName, String visibility, String projectId) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileFolder p = folder(c, parentId, cache);
        if (p != null && (p.isDeleted() || level(c, p, cache) < 2)) throw OpsException.notFound("folder");
        String n = name(rawName, "Folder");
        requireFreeName(c, parentId, n, null);
        FileFolder f = new FileFolder(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org()); f.setParentId(parentId); f.setName(n); f.setOwnerEmail(c.email()); f.setCreatedAt(Instant.now());
        String v = str(visibility);
        if (!v.isEmpty()) { if (!Set.of("PRIVATE", "WORKSPACE").contains(v)) throw OpsException.invalid("INVALID_VISIBILITY", "Visibility is PRIVATE or WORKSPACE."); f.setVisibility(v); }
        if (p != null) f.setVisibility(v.isEmpty() ? p.getVisibility() : v);
        if (!str(projectId).isEmpty()) f.setProjectId(str(projectId));
        mongo.insert(f);
        return folderView(f, 2);
    }

    public Map<String, Object> renameFolder(OpsContext.Ctx c, String id, String rawName) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileFolder f = folder(c, id, cache);
        if (f.isDeleted() || level(c, f, cache) < 2) throw OpsException.notFound("folder");
        String n = name(rawName, "Folder"); requireFreeName(c, f.getParentId(), n, id);
        f.setName(n); mongo.save(f);
        return folderView(f, 2);
    }

    public Map<String, Object> moveFolder(OpsContext.Ctx c, String id, String newParentId) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileFolder f = folder(c, id, cache);
        if (f.isDeleted() || level(c, f, cache) < 2) throw OpsException.notFound("folder");
        FileFolder np = folder(c, newParentId, cache);
        if (np != null) {
            if (np.isDeleted() || level(c, np, cache) < 2) throw OpsException.notFound("folder");
            for (FileFolder cur = np; cur != null; cur = cur.getParentId() == null ? null : folder(c, cur.getParentId(), cache))
                if (cur.getId().equals(id)) throw OpsException.invalid("CYCLE", "A folder can't be moved into itself.");
        }
        requireFreeName(c, newParentId, f.getName(), id);
        f.setParentId(newParentId); mongo.save(f);
        return folderView(f, 2);
    }

    /** Who can see a folder. Only its owner or a workspace admin can change this. */
    public Map<String, Object> shareFolder(OpsContext.Ctx c, String id, String visibility, Map<String, String> acl, Boolean inherit) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileFolder f = folder(c, id, cache);
        if (!c.manager() && !c.email().equalsIgnoreCase(f.getOwnerEmail())) throw OpsException.notFound("folder");
        if (visibility != null) { if (!Set.of("PRIVATE", "WORKSPACE").contains(visibility)) throw OpsException.invalid("INVALID_VISIBILITY", "Visibility is PRIVATE or WORKSPACE."); f.setVisibility(visibility); }
        if (acl != null) {
            if (acl.size() > 200) throw OpsException.invalid("TOO_MANY", "At most 200 people per folder.");
            Map<String, String> clean = new HashMap<>();
            for (Map.Entry<String, String> e : acl.entrySet()) {
                String em = str(e.getKey()).toLowerCase(Locale.ROOT);
                if (!em.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw OpsException.invalid("INVALID_EMAIL", "Enter valid emails.");
                if (!Set.of("VIEW", "EDIT").contains(e.getValue())) throw OpsException.invalid("INVALID_LEVEL", "Access is VIEW or EDIT.");
                clean.put(em.replace('.', '\u2024'), e.getValue()); // dots are not allowed in stored map keys
            }
            Map<String, String> fixed = new HashMap<>(); clean.forEach((k, v) -> fixed.put(k, v));
            f.setAcl(fixed);
        }
        if (inherit != null && f.getParentId() != null) f.setInherit(inherit);
        mongo.save(f);
        return folderView(f, 2);
    }

    private List<String> subtree(OpsContext.Ctx c, String rootId) {
        List<String> all = new ArrayList<>(List.of(rootId)); Deque<String> q = new ArrayDeque<>(all);
        while (!q.isEmpty() && all.size() < 5000) for (FileFolder ch : mongo.find(Query.query(org(c).and("parentId").is(q.poll())), FileFolder.class)) { all.add(ch.getId()); q.add(ch.getId()); }
        return all;
    }

    public void trashFolder(OpsContext.Ctx c, String id) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileFolder f = folder(c, id, cache);
        if (f.isDeleted() || level(c, f, cache) < 2) throw OpsException.notFound("folder");
        List<String> ids = subtree(c, id); Instant now = Instant.now();
        if (mongo.exists(Query.query(org(c).and("folderId").in(ids).and("deleted").is(false).and("lockedBy").ne(null)), FileItem.class)) throw OpsException.conflict("HAS_LOCKED_FILES", "Some files in this folder are checked out. Check them in first.");
        mongo.updateMulti(Query.query(org(c).and("_id").in(ids).and("deleted").is(false)), new Update().set("deleted", true).set("deletedAt", now), FileFolder.class);
        mongo.updateMulti(Query.query(org(c).and("folderId").in(ids).and("deleted").is(false)), new Update().set("deleted", true).set("deletedAt", now).set("deletedBy", c.email()), FileItem.class);
    }

    // ───────────── files ─────────────
    public List<Map<String, Object>> files(OpsContext.Ctx c, String folderId) {
        Map<String, FileFolder> cache = new HashMap<>();
        Criteria cr = org(c).and("deleted").is(false);
        if (folderId == null) cr = cr.and("folderId").is(null).and("createdBy").is(c.email());
        else { FileFolder f = folder(c, folderId, cache); if (f.isDeleted() || level(c, f, cache) < 1) throw OpsException.notFound("folder"); cr = cr.and("folderId").is(folderId); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (FileItem it : mongo.find(Query.query(cr).with(Sort.by("name")).limit(1000), FileItem.class)) out.add(fileView(it, fileLevel(c, it, cache)));
        return out;
    }

    public Map<String, Object> file(OpsContext.Ctx c, String id) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileItem it = item(c, id, 1, cache);
        Map<String, Object> m = fileView(it, fileLevel(c, it, cache));
        List<Map<String, Object>> vs = new ArrayList<>();
        for (FileItem.Ver v : it.getVersions()) vs.add(Map.of("number", v.getNumber(), "size", v.getSize(), "by", v.getUploadedBy(), "at", v.getAt(), "note", v.getNote() == null ? "" : v.getNote()));
        m.put("versions", vs); m.put("legalHoldReason", it.getLegalHoldReason());
        return m;
    }

    public long usedBytes(OpsContext.Ctx c) {
        var agg = Aggregation.newAggregation(Aggregation.match(org(c)), Aggregation.unwind("versions"), Aggregation.group().sum("versions.size").as("total"));
        org.bson.Document d = mongo.aggregate(agg, "file_items", org.bson.Document.class).getUniqueMappedResult();
        return d == null ? 0 : ((Number) d.get("total")).longValue();
    }

    private FileItem.Ver storeVersion(OpsContext.Ctx c, MultipartFile file, String note) {
        if (file == null || file.isEmpty()) throw OpsException.invalid("EMPTY_FILE", "Choose a file with something in it.");
        long planMb = com.prowosma.backend.config.TenantGate.quota(c.org(), "storageMb"); long effectiveMb = planMb > 0 ? Math.min(quotaMb, planMb) : quotaMb;
        if (usedBytes(c) + file.getSize() > effectiveMb * 1024 * 1024) throw OpsException.conflict("QUOTA_EXCEEDED", "This workspace is out of file storage.");
        String n = str(note); if (n.length() > 300) throw OpsException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        FileItem.Ver v = new FileItem.Ver();
        try (InputStream in = file.getInputStream()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256"); byte[] buf = new byte[8192]; int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            v.setSha256(HexFormat.of().formatHex(md.digest()));
            v.setStoredName(storage.store(file));
        } catch (IOException e) { throw OpsException.invalid("UPLOAD_REJECTED", e.getMessage() == null ? "That file was not accepted." : e.getMessage()); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        v.setText(searchableText(file));
        if (v.getText() != null) { v.setTextStatus("INDEXED"); v.setTextMethod("TEXT"); v.setTextAt(Instant.now()); }
        else v.setTextStatus(FileText.supported(file.getOriginalFilename(), file.getContentType()) ? "PENDING" : "UNSUPPORTED");
        v.setSize(file.getSize()); v.setContentType(file.getContentType() == null ? "application/octet-stream" : file.getContentType()); v.setUploadedBy(c.email()); v.setAt(Instant.now()); v.setNote(n.isEmpty() ? null : n);
        return v;
    }

    private static final Set<String> TEXT_EXT = Set.of("txt", "md", "csv", "json", "log", "tsv");
    private static final int TEXT_MAX_BYTES = 1_000_000, TEXT_MAX_CHARS = 100_000;

    /** The text of a small plain-text file so it can be searched. Other kinds of file (PDF, Word, images) are not read: that would need text extraction or OCR, which is not built. */
    static String searchableText(MultipartFile file) {
        String n = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        String ext = n.contains(".") ? n.substring(n.lastIndexOf('.') + 1) : "";
        String ct = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        if (file.getSize() > TEXT_MAX_BYTES || !(TEXT_EXT.contains(ext) || ct.startsWith("text/plain") || ct.startsWith("text/markdown") || ct.startsWith("text/csv") || ct.equals("application/json"))) return null;
        try (InputStream in = file.getInputStream()) {
            byte[] b = in.readNBytes(TEXT_MAX_BYTES);
            java.nio.charset.CharsetDecoder dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder();    // a file that is not valid UTF-8 is not treated as text
            String t = dec.decode(java.nio.ByteBuffer.wrap(b)).toString();
            if (t.indexOf('\u0000') >= 0) return null;
            return t.length() > TEXT_MAX_CHARS ? t.substring(0, TEXT_MAX_CHARS) : t;
        } catch (IOException e) { return null; }
    }

    private static List<String> tags(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof Collection<?> col) for (Object o : col) { String t = str(o).toLowerCase(Locale.ROOT); if (!t.isEmpty()) { if (t.length() > 40) throw OpsException.invalid("INVALID_TAG", "A tag is at most 40 characters."); if (!out.contains(t)) out.add(t); } }
        if (out.size() > 20) throw OpsException.invalid("INVALID_TAG", "At most 20 tags.");
        return out;
    }

    public Map<String, Object> upload(OpsContext.Ctx c, MultipartFile file, String folderId, String description, String category, List<String> tagList) {
        Map<String, FileFolder> cache = new HashMap<>();
        if (folderId != null) { FileFolder f = folder(c, folderId, cache); if (f.isDeleted() || level(c, f, cache) < 2) throw OpsException.notFound("folder"); }
        String n = name(file == null ? null : file.getOriginalFilename(), "File");
        Criteria clash = org(c).and("deleted").is(false).and("folderId").is(folderId).and("name").regex("^" + Pattern.quote(n) + "$", "i");
        if (folderId == null) clash = clash.and("createdBy").is(c.email());
        FileItem existing = mongo.findOne(Query.query(clash), FileItem.class);
        if (existing != null) throw OpsException.conflict("NAME_EXISTS", "A file with that name is already in this folder. Upload it as a new version instead.").with("existingId", existing.getId());
        String desc = str(description), cat = str(category);
        if (desc.length() > 1000 || cat.length() > 60) throw OpsException.invalid("INVALID_METADATA", "The description is at most 1,000 characters and the category 60.");
        FileItem.Ver v = storeVersion(c, file, null); v.setNumber(1);
        FileItem it = new FileItem(); it.setId(UUID.randomUUID().toString()); it.setOrganizationId(c.org()); it.setFolderId(folderId); it.setName(n); it.setDescription(desc.isEmpty() ? null : desc); it.setCategory(cat.isEmpty() ? null : cat); it.setTags(tags(tagList)); it.setCreatedBy(c.email()); it.setCreatedAt(Instant.now()); it.setUpdatedAt(Instant.now()); it.getVersions().add(v);
        mongo.insert(it);
        Map<String, Object> out = fileView(it, 2);
        List<Map<String, Object>> dups = new ArrayList<>();
        for (FileItem d : mongo.find(Query.query(org(c).and("versions.sha256").is(v.getSha256()).and("deleted").is(false).and("_id").ne(it.getId())).limit(20), FileItem.class))
            if (fileLevel(c, d, cache) > 0) dups.add(Map.of("id", d.getId(), "name", d.getName()));
        out.put("duplicates", dups);
        return out;
    }

    private FileItem addVersion(OpsContext.Ctx c, FileItem it, FileItem.Ver v) {
        if (it.getVersions().size() >= MAX_VERSIONS) throw OpsException.conflict("TOO_MANY_VERSIONS", "This file has reached " + MAX_VERSIONS + " versions.");
        for (FileItem.Ver old : it.getVersions()) if (old.getText() != null || "PENDING".equals(old.getTextStatus())) { old.setText(null); old.setTextStatus("SUPERSEDED"); }   // only the current version is searched; keeps the document small
        v.setNumber(it.current().getNumber() + 1); it.getVersions().add(v); it.setUpdatedAt(Instant.now());
        mongo.updateMulti(Query.query(org(c).and("fileId").is(it.getId()).and("status").is("OPEN")), new Update().set("status", "SUPERSEDED").set("closedAt", Instant.now()), "file_approvals");
        try { return mongo.save(it); } catch (OptimisticLockingFailureException e) { throw OpsException.conflict("BUSY", "Someone changed this file at the same moment. Try again."); }
    }

    public Map<String, Object> newVersion(OpsContext.Ctx c, String id, MultipartFile file, String note) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileItem it = item(c, id, 2, cache);
        if (it.isDeleted()) throw OpsException.notFound("file");
        if (it.getLockedBy() != null && !it.getLockedBy().equalsIgnoreCase(c.email())) throw OpsException.conflict("LOCKED", "Checked out by " + it.getLockedBy() + ".");
        return fileView(addVersion(c, it, storeVersion(c, file, note)), 2);
    }

    public Map<String, Object> restoreVersion(OpsContext.Ctx c, String id, int number) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileItem it = item(c, id, 2, cache);
        if (it.isDeleted()) throw OpsException.notFound("file");
        if (it.getLockedBy() != null && !it.getLockedBy().equalsIgnoreCase(c.email())) throw OpsException.conflict("LOCKED", "Checked out by " + it.getLockedBy() + ".");
        FileItem.Ver old = it.getVersions().stream().filter(x -> x.getNumber() == number).findFirst().orElseThrow(() -> OpsException.notFound("version"));
        FileItem.Ver v = new FileItem.Ver(); v.setStoredName(old.getStoredName()); v.setContentType(old.getContentType()); v.setSize(old.getSize()); v.setSha256(old.getSha256()); v.setUploadedBy(c.email()); v.setAt(Instant.now()); v.setNote("Restored version " + number); v.setTextStatus(FileText.supported(it.getName(), old.getContentType()) ? "PENDING" : "UNSUPPORTED");
        return fileView(addVersion(c, it, v), 2);
    }

    public Map<String, Object> checkOut(OpsContext.Ctx c, String id) {
        Map<String, FileFolder> cache = new HashMap<>();
        item(c, id, 2, cache);
        FileItem got = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("deleted").is(false).orOperator(Criteria.where("lockedBy").is(null), Criteria.where("lockedBy").is(c.email()))),
                new Update().set("lockedBy", c.email()).set("lockedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), FileItem.class);
        if (got == null) throw OpsException.conflict("LOCKED", "Someone else has it checked out.");
        return fileView(got, 2);
    }

    /** The person who checked it out, or a workspace admin, can check it in (optionally with a new version). */
    public Map<String, Object> checkIn(OpsContext.Ctx c, String id, MultipartFile file, String note) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileItem it = item(c, id, 2, cache);
        if (it.getLockedBy() == null) throw OpsException.conflict("NOT_LOCKED", "It isn't checked out.");
        if (!c.manager() && !it.getLockedBy().equalsIgnoreCase(c.email())) throw OpsException.forbidden("Only " + it.getLockedBy() + " or a workspace admin can check this in.");
        if (file != null && !file.isEmpty()) { FileItem.Ver v = storeVersion(c, file, note); it = addVersion(c, it, v); }
        it.setLockedBy(null); it.setLockedAt(null);
        try { return fileView(mongo.save(it), 2); } catch (OptimisticLockingFailureException e) { throw OpsException.conflict("BUSY", "Someone changed this file at the same moment. Try again."); }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> edit(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Map<String, FileFolder> cache = new HashMap<>();
        FileItem it = item(c, id, 2, cache);
        if (it.isDeleted()) throw OpsException.notFound("file");
        if (b.containsKey("name")) {
            String n = name(str(b.get("name")), "File");
            Criteria clash = org(c).and("deleted").is(false).and("folderId").is(it.getFolderId()).and("_id").ne(id).and("name").regex("^" + Pattern.quote(n) + "$", "i");
            if (mongo.exists(Query.query(clash), FileItem.class)) throw OpsException.conflict("NAME_EXISTS", "A file with that name is already here.");
            it.setName(n);
        }
        if (b.containsKey("description")) { String d = str(b.get("description")); if (d.length() > 1000) throw OpsException.invalid("INVALID_METADATA", "The description is at most 1,000 characters."); it.setDescription(d.isEmpty() ? null : d); }
        if (b.containsKey("category")) { String d = str(b.get("category")); if (d.length() > 60) throw OpsException.invalid("INVALID_METADATA", "The category is at most 60 characters."); it.setCategory(d.isEmpty() ? null : d); }
        if (b.containsKey("tags")) it.setTags(tags(b.get("tags")));
        if (b.containsKey("expiresOn")) { String d = str(b.get("expiresOn")); if (!d.isEmpty()) { try { LocalDate.parse(d); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", "Enter the date as year-month-day."); } } it.setExpiresOn(d.isEmpty() ? null : d); }
        if (b.containsKey("folderId")) {
            String to = b.get("folderId") == null ? null : str(b.get("folderId"));
            if (to != null) { FileFolder f = folder(c, to, cache); if (f.isDeleted() || level(c, f, cache) < 2) throw OpsException.notFound("folder"); }
            it.setFolderId(to);
        }
        it.setUpdatedAt(Instant.now());
        try { return fileView(mongo.save(it), 2); } catch (OptimisticLockingFailureException e) { throw OpsException.conflict("BUSY", "Someone changed this file at the same moment. Try again."); }
    }

    private static final Set<String> BOARD_IMAGES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp");

    /**
     * A picture placed on a whiteboard. The board decides who may see it (anyone who can open the board), after it checked, when the picture was placed, that the person placing it could see the file.
     * Only picture types a browser can show safely are served this way, and a file in the bin is not.
     */
    public Download pictureForBoard(OpsContext.Ctx c, String id) {
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileItem.class);
        if (it == null || it.isDeleted()) throw OpsException.notFound("picture");
        FileItem.Ver v = it.current();
        if (v == null || !BOARD_IMAGES.contains(v.getContentType())) throw OpsException.notFound("picture");
        return open(it, null, true);
    }

    public Download download(OpsContext.Ctx c, String id, Integer versionNo, boolean inline) {
        FileItem it = item(c, id, 1, new HashMap<>());
        if (it.isDeleted()) throw OpsException.notFound("file");
        return open(it, versionNo, inline);
    }

    private Download open(FileItem it, Integer versionNo, boolean inline) {
        FileItem.Ver v = versionNo == null ? it.current() : it.getVersions().stream().filter(x -> x.getNumber() == versionNo).findFirst().orElse(null);
        if (v == null) throw OpsException.notFound("version");
        try { return new Download(it.getName(), v.getContentType(), v.getSize(), storage.openStream(v.getStoredName()), inline && INLINE_OK.contains(v.getContentType())); }
        catch (IOException e) { throw OpsException.notFound("stored file"); }
    }

    /** Looks at names, descriptions, categories and tags, and inside the current version of plain-text files (txt, md, csv, json, log), for what the person is allowed to see. PDF, Word and image contents are not searched. */
    public List<Map<String, Object>> search(OpsContext.Ctx c, String q, String tag, String category) {
        Criteria cr = org(c).and("deleted").is(false);
        String s = str(q);
        if (!s.isEmpty()) { if (s.length() > 100) throw OpsException.invalid("INVALID_QUERY", "Search for at most 100 characters."); String rx = Pattern.quote(s); cr = cr.orOperator(Criteria.where("name").regex(rx, "i"), Criteria.where("description").regex(rx, "i"), Criteria.where("tags").regex(rx, "i"), Criteria.where("versions.text").regex(rx, "i")); }
        if (!str(tag).isEmpty()) cr = cr.and("tags").is(str(tag).toLowerCase(Locale.ROOT));
        if (!str(category).isEmpty()) cr = cr.and("category").is(str(category));
        Map<String, FileFolder> cache = new HashMap<>(); List<Map<String, Object>> out = new ArrayList<>();
        String needle = s.toLowerCase(Locale.ROOT);
        for (FileItem it : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(1000), FileItem.class)) {
            boolean meta = needle.isEmpty() || str(it.getName()).toLowerCase(Locale.ROOT).contains(needle) || str(it.getDescription()).toLowerCase(Locale.ROOT).contains(needle) || it.getTags().stream().anyMatch(t -> t.contains(needle));
            boolean content = !needle.isEmpty() && it.current() != null && it.current().getText() != null && it.current().getText().toLowerCase(Locale.ROOT).contains(needle);
            if (!meta && !content) continue;      // an older version matched, or the match was only a pattern accident: the current file is what counts
            int lv = fileLevel(c, it, cache);
            if (lv > 0) { Map<String, Object> v = fileView(it, lv); if (!meta) { v.put("matchedIn", "content"); v.put("matchedVia", it.current().getTextMethod()); } out.add(v); if (out.size() >= 200) break; } }
        return out;
    }

    public List<Map<String, Object>> expiring(OpsContext.Ctx c, int days) {
        String limit = LocalDate.now().plusDays(Math.max(0, Math.min(days, 365))).toString();
        Map<String, FileFolder> cache = new HashMap<>(); List<Map<String, Object>> out = new ArrayList<>();
        for (FileItem it : mongo.find(Query.query(org(c).and("deleted").is(false).and("expiresOn").ne(null).lte(limit)).with(Sort.by("expiresOn")).limit(500), FileItem.class)) { int lv = fileLevel(c, it, cache); if (lv > 0) out.add(fileView(it, lv)); }
        return out;
    }

    // ───────────── recycle bin, hold, retention ─────────────
    public void trash(OpsContext.Ctx c, String id) {
        FileItem it = item(c, id, 2, new HashMap<>());
        if (it.isDeleted()) return;
        if (it.getLockedBy() != null && !it.getLockedBy().equalsIgnoreCase(c.email()) && !c.manager()) throw OpsException.conflict("LOCKED", "Checked out by " + it.getLockedBy() + ".");
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("deleted", true).set("deletedAt", Instant.now()).set("deletedBy", c.email()), FileItem.class);
        mongo.updateMulti(Query.query(org(c).and("fileId").is(id)), new Update().set("revoked", true), FileShare.class);
    }

    public List<Map<String, Object>> bin(OpsContext.Ctx c) {
        Map<String, FileFolder> cache = new HashMap<>(); List<Map<String, Object>> out = new ArrayList<>();
        for (FileItem it : mongo.find(Query.query(org(c).and("deleted").is(true)).with(Sort.by(Sort.Direction.DESC, "deletedAt")).limit(500), FileItem.class))
            if (c.manager() || c.email().equalsIgnoreCase(it.getDeletedBy())) { Map<String, Object> m = fileView(it, 2); m.put("deletedAt", it.getDeletedAt()); m.put("deletedBy", it.getDeletedBy()); out.add(m); }
        return out;
    }

    public Map<String, Object> restore(OpsContext.Ctx c, String id) {
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id).and("deleted").is(true)), FileItem.class);
        if (it == null || !(c.manager() || c.email().equalsIgnoreCase(it.getDeletedBy()))) throw OpsException.notFound("file");
        String folder = it.getFolderId();
        FileFolder f = folder == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(folder)), FileFolder.class);
        Update u = new Update().set("deleted", false).unset("deletedAt").unset("deletedBy");
        if (folder != null && (f == null || f.isDeleted())) u.set("folderId", null); // its folder is gone, so it goes back to the person's own space
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), u, FileItem.class);
        return fileView(mongo.findOne(Query.query(org(c).and("_id").is(id)), FileItem.class), 2);
    }

    /** Deletes for good. Refused while a legal hold or retention date applies. */
    public void purge(OpsContext.Ctx c, String id) {
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id).and("deleted").is(true)), FileItem.class);
        if (it == null || !(c.manager() || c.email().equalsIgnoreCase(it.getDeletedBy()))) throw OpsException.notFound("file");
        String why = blocked(it);
        if (why != null) throw OpsException.conflict("RETAINED", why);
        purgeNow(it);
    }

    private static String blocked(FileItem it) {
        if (it.isLegalHold()) return "This file is under a legal hold.";
        if (it.getRetainUntil() != null && it.getRetainUntil().compareTo(LocalDate.now().toString()) > 0) return "This file must be kept until " + it.getRetainUntil() + ".";
        return null;
    }

    private void purgeNow(FileItem it) {
        mongo.remove(Query.query(Criteria.where("_id").is(it.getId())), FileItem.class);
        mongo.remove(Query.query(Criteria.where("fileId").is(it.getId())), FileShare.class);
        Set<String> names = new HashSet<>(); it.getVersions().forEach(v -> names.add(v.getStoredName()));
        for (String s : names) {
            if (mongo.exists(Query.query(Criteria.where("versions.storedName").is(s)), FileItem.class)) continue; // another file still points at it
            try { storage.delete(s); } catch (IOException ignored) { /* an orphan on disk is harmless; the record is gone */ }
        }
    }

    public Map<String, Object> setHold(OpsContext.Ctx c, String id, boolean hold, String reason) {
        c.requireManager();
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileItem.class);
        if (it == null) throw OpsException.notFound("file");
        String r = str(reason);
        if (hold && (r.isEmpty() || r.length() > 300)) throw OpsException.invalid("INVALID_REASON", "Say why, in up to 300 characters.");
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("legalHold", hold).set("legalHoldReason", hold ? r : null), FileItem.class);
        return Map.of("id", id, "legalHold", hold);
    }

    /** Retention can be set or extended, never shortened. */
    public Map<String, Object> setRetention(OpsContext.Ctx c, String id, String until) {
        c.requireManager();
        FileItem it = mongo.findOne(Query.query(org(c).and("_id").is(id)), FileItem.class);
        if (it == null) throw OpsException.notFound("file");
        String d = str(until);
        try { LocalDate.parse(d); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", "Enter the date as year-month-day."); }
        if (it.getRetainUntil() != null && d.compareTo(it.getRetainUntil()) < 0) throw OpsException.conflict("CANNOT_SHORTEN", "A retention date can be extended but not shortened.");
        mongo.updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("retainUntil", d), FileItem.class);
        return Map.of("id", id, "retainUntil", d);
    }

    /** Daily clean-up of the recycle bin. Hold and retention are always honoured. */
    public int sweepBin() {
        int n = 0;
        Instant cutoff = Instant.now().minus(trashDays, ChronoUnit.DAYS);
        for (FileItem it : mongo.find(Query.query(Criteria.where("deleted").is(true).and("deletedAt").lt(cutoff)).limit(500), FileItem.class)) if (blocked(it) == null) { purgeNow(it); n++; }
        return n;
    }

    // ───────────── share links ─────────────
    private static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public Map<String, Object> createShare(OpsContext.Ctx c, String fileId, Integer days, String password, Integer maxDownloads) {
        FileItem it = item(c, fileId, 2, new HashMap<>());
        if (it.isDeleted()) throw OpsException.notFound("file");
        int d = days == null ? 7 : days;
        if (d < 1 || d > 365) throw OpsException.invalid("INVALID_EXPIRY", "A link lasts 1 to 365 days.");
        if (maxDownloads != null && (maxDownloads < 1 || maxDownloads > 10000)) throw OpsException.invalid("INVALID_LIMIT", "The download limit is 1 to 10,000.");
        String pw = password == null ? "" : password;
        if (!pw.isEmpty() && (pw.length() < 8 || pw.length() > 72)) throw OpsException.invalid("INVALID_PASSWORD", "A link password is 8 to 72 characters.");
        byte[] raw = new byte[32]; RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        FileShare s = new FileShare(); s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setFileId(fileId); s.setTokenHash(hash(token)); s.setPasswordHash(pw.isEmpty() ? null : encoder.encode(pw));
        s.setExpiresAt(Instant.now().plus(d, ChronoUnit.DAYS)); s.setMaxDownloads(maxDownloads); s.setCreatedBy(c.email()); s.setCreatedAt(Instant.now());
        mongo.insert(s);
        return Map.of("id", s.getId(), "token", token, "path", "/shared-file/" + token, "expiresAt", s.getExpiresAt(), "passwordProtected", s.getPasswordHash() != null);
    }

    public List<Map<String, Object>> shares(OpsContext.Ctx c, String fileId) {
        item(c, fileId, 2, new HashMap<>());
        List<Map<String, Object>> out = new ArrayList<>();
        for (FileShare s : mongo.find(Query.query(org(c).and("fileId").is(fileId)).with(Sort.by(Sort.Direction.DESC, "createdAt")), FileShare.class)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", s.getId()); m.put("expiresAt", s.getExpiresAt()); m.put("downloads", s.getDownloads()); m.put("maxDownloads", s.getMaxDownloads()); m.put("passwordProtected", s.getPasswordHash() != null); m.put("revoked", s.isRevoked()); m.put("createdBy", s.getCreatedBy());
            out.add(m);
        }
        return out;
    }

    public void revokeShare(OpsContext.Ctx c, String shareId) {
        FileShare s = mongo.findOne(Query.query(org(c).and("_id").is(shareId)), FileShare.class);
        if (s == null) throw OpsException.notFound("link");
        item(c, s.getFileId(), 2, new HashMap<>());
        mongo.updateFirst(Query.query(org(c).and("_id").is(shareId)), new Update().set("revoked", true), FileShare.class);
    }

    private OpsException gone() { return new OpsException(org.springframework.http.HttpStatus.NOT_FOUND, "LINK_UNAVAILABLE", "This link isn't available."); }

    private FileShare liveShare(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) throw gone();
        FileShare s = mongo.findOne(Query.query(Criteria.where("tokenHash").is(hash(token))), FileShare.class);
        if (s == null || s.isRevoked() || s.getExpiresAt().isBefore(Instant.now()) || s.getFailedAttempts() >= 10 || s.getMaxDownloads() != null && s.getDownloads() >= s.getMaxDownloads()) throw gone();
        com.prowosma.backend.config.TenantGate.require(s.getOrganizationId());
        return s;
    }

    public Map<String, Object> publicInfo(String token) {
        FileShare s = liveShare(token);
        FileItem it = mongo.findOne(Query.query(Criteria.where("_id").is(s.getFileId()).and("organizationId").is(s.getOrganizationId()).and("deleted").is(false)), FileItem.class);
        if (it == null || it.current() == null) throw gone();
        return Map.of("name", it.getName(), "size", it.current().getSize(), "passwordRequired", s.getPasswordHash() != null, "expiresAt", s.getExpiresAt());
    }

    /** The only way a person without an account gets a file. Wrong passwords are counted, and ten wrong ones lock the link. */
    public Download publicDownload(String token, String password) {
        FileShare s = liveShare(token);
        FileItem it = mongo.findOne(Query.query(Criteria.where("_id").is(s.getFileId()).and("organizationId").is(s.getOrganizationId()).and("deleted").is(false)), FileItem.class);
        if (it == null || it.current() == null) throw gone();
        if (s.getPasswordHash() != null) {
            if (password == null || !encoder.matches(password, s.getPasswordHash())) {
                mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().inc("failedAttempts", 1), FileShare.class);
                throw new OpsException(org.springframework.http.HttpStatus.FORBIDDEN, "WRONG_PASSWORD", "That password isn't right.");
            }
        }
        Criteria claim = Criteria.where("_id").is(s.getId()).and("revoked").is(false);
        if (s.getMaxDownloads() != null) claim = claim.and("downloads").lt(s.getMaxDownloads());
        if (mongo.findAndModify(Query.query(claim), new Update().inc("downloads", 1).set("failedAttempts", 0), FileShare.class) == null) throw gone();
        return open(it, null, false);
    }

    // ───────────── storage analytics ─────────────
    public Map<String, Object> analytics(OpsContext.Ctx c) {
        Map<String, Long> byUser = new TreeMap<>(); long bin = 0, total = 0; int count = 0;
        List<Map<String, Object>> largest = new ArrayList<>(); Map<String, FileFolder> cache = new HashMap<>();
        for (FileItem it : mongo.find(Query.query(org(c)), FileItem.class)) {
            long size = it.getVersions().stream().mapToLong(FileItem.Ver::getSize).sum();
            total += size; if (it.isDeleted()) bin += size; else count++;
            if (c.manager() || c.email().equalsIgnoreCase(it.getCreatedBy())) byUser.merge(it.getCreatedBy(), size, Long::sum);
            if (!it.isDeleted() && fileLevel(c, it, cache) > 0) largest.add(Map.of("id", it.getId(), "name", it.getName(), "bytes", size));
        }
        largest.sort((a, b) -> Long.compare((Long) b.get("bytes"), (Long) a.get("bytes")));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("usedBytes", total); m.put("quotaBytes", quotaMb * 1024 * 1024); m.put("binBytes", bin); m.put("files", count); m.put("byPerson", byUser); m.put("largest", largest.subList(0, Math.min(10, largest.size())));
        return m;
    }
}
