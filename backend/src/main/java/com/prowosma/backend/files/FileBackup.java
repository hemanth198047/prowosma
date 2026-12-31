package com.prowosma.backend.files;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.FileStorageService;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;

/**
 * Backup and restore of the file library, as one ZIP a manager downloads and keeps. The ZIP holds a manifest (folders, files, every version, hold and retention) and each
 * distinct stored file once, named by its SHA-256. Restore never overwrites anything: it checks every file against its checksum first, then creates a new folder called
 * "Restored ..." holding everything, visible to managers only until they share it. Share links, passwords and folder permissions are deliberately not in the backup.
 * This is a library-level copy for moving or recovering files; it does not replace backups of the database and the storage disk or bucket.
 */
@Service
public class FileBackup {
    static final String FORMAT = "prowosma-files-backup/1";
    static final int MAX_ENTRIES = 200_000;
    private static final ObjectMapper OM = new ObjectMapper();
    private final MongoTemplate mongo; private final FileStorageService storage; private final FilesService files;
    @Value("${app.files.backup.max-mb:2048}") private long maxMb;

    public FileBackup(MongoTemplate mongo, FileStorageService storage, FilesService files) { this.mongo = mongo; this.storage = storage; this.files = files; }

    /** A finished backup in a temporary file, deleted once it has been read. */
    public record Archive(Path path, long size, String sha256) {}

    public Archive export(OpsContext.Ctx c) {
        c.requireManager();
        List<FileFolder> folders = mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("deleted").is(false)).limit(100_000), FileFolder.class);
        Set<String> liveFolders = new HashSet<>(); folders.forEach(f -> liveFolders.add(f.getId()));
        List<FileItem> items = new ArrayList<>();
        for (FileItem it : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("deleted").is(false)).limit(200_000), FileItem.class)) if (it.getFolderId() == null || liveFolders.contains(it.getFolderId())) items.add(it);
        long total = 0; Set<String> seen = new HashSet<>(); for (FileItem it : items) for (FileItem.Ver v : it.getVersions()) if (seen.add(v.getSha256())) total += v.getSize();
        if (total > maxMb * 1024 * 1024) throw OpsException.conflict("TOO_LARGE_FOR_BACKUP", "This library is over " + maxMb + " MB, which is the most one backup file can hold here. Use the storage provider's own backup for a library this size.");
        Path tmp;
        try {
            tmp = Files.createTempFile("files-backup", ".zip");
            Map<String, Object> manifest = new LinkedHashMap<>(); manifest.put("format", FORMAT); manifest.put("organizationId", c.org()); manifest.put("createdAt", Instant.now().toString()); manifest.put("createdBy", c.email());
            List<Map<String, Object>> fl = new ArrayList<>(), il = new ArrayList<>(); List<String> missing = new ArrayList<>();
            for (FileFolder f : folders) { Map<String, Object> m = new LinkedHashMap<>(); m.put("id", f.getId()); m.put("parentId", liveFolders.contains(f.getParentId()) ? f.getParentId() : null); m.put("name", f.getName()); m.put("owner", f.getOwnerEmail()); m.put("visibility", f.getVisibility()); fl.add(m); }
            Set<String> written = new HashSet<>(); long versions = 0, bytes = 0;
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                for (FileItem it : items) {
                    Map<String, Object> m = new LinkedHashMap<>(); m.put("id", it.getId()); m.put("folderId", it.getFolderId()); m.put("name", it.getName()); m.put("description", it.getDescription()); m.put("category", it.getCategory()); m.put("tags", it.getTags());
                    m.put("createdBy", it.getCreatedBy()); m.put("legalHold", it.isLegalHold()); m.put("legalHoldReason", it.getLegalHoldReason()); m.put("retainUntil", it.getRetainUntil()); m.put("expiresOn", it.getExpiresOn());
                    List<Map<String, Object>> vl = new ArrayList<>();
                    for (FileItem.Ver v : it.getVersions()) {
                        Map<String, Object> vm = new LinkedHashMap<>(); vm.put("number", v.getNumber()); vm.put("sha256", v.getSha256()); vm.put("size", v.getSize()); vm.put("contentType", v.getContentType()); vm.put("uploadedBy", v.getUploadedBy()); vm.put("at", v.getAt() == null ? null : v.getAt().toString()); vm.put("note", v.getNote());
                        if (written.contains(v.getSha256())) { vl.add(vm); versions++; continue; }
                        try (InputStream in = storage.openStream(v.getStoredName())) {
                            z.putNextEntry(new ZipEntry("blobs/" + v.getSha256())); in.transferTo(z); z.closeEntry(); written.add(v.getSha256()); bytes += v.getSize();
                        } catch (IOException e) { missing.add(it.getName() + " v" + v.getNumber()); vm.put("missing", true); }
                        vl.add(vm); versions++;
                    }
                    m.put("versions", vl); il.add(m);
                }
                manifest.put("folders", fl); manifest.put("files", il); manifest.put("missing", missing);
                z.putNextEntry(new ZipEntry("manifest.json")); z.write(OM.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest)); z.closeEntry();
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256"); try (InputStream in = Files.newInputStream(tmp)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) md.update(b, 0, n); }
            String sha = HexFormat.of().formatHex(md.digest());
            mongo.insert(new Document("organizationId", c.org()).append("kind", "EXPORT").append("by", c.email()).append("at", new Date()).append("folders", fl.size()).append("files", il.size()).append("versions", versions).append("bytes", bytes).append("missing", missing.size()).append("sha256", sha), "file_backups");
            FileAudit.log(mongo, c, null, "BACKUP_EXPORTED", il.size() + " file(s), " + versions + " version(s), " + missing.size() + " missing");
            return new Archive(tmp, Files.size(tmp), sha);
        } catch (IOException | java.security.NoSuchAlgorithmException e) { throw OpsException.conflict("BACKUP_FAILED", "The backup couldn't be made."); }
    }

    public List<Map<String, Object>> history(OpsContext.Ctx c) {
        c.requireManager(); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by(Sort.Direction.DESC, "at")).limit(50), Document.class, "file_backups")) { Map<String, Object> m = new LinkedHashMap<>(d); m.remove("_id"); m.remove("organizationId"); m.put("at", d.getDate("at").toInstant().toString()); out.add(m); }
        return out;
    }

    private static String safeEntry(String n) { if (n.startsWith("/") || n.contains("..") || n.contains("\\") || n.contains(":")) throw OpsException.invalid("INVALID_BACKUP", "The backup file contains an unsafe path."); return n; }

    public Map<String, Object> restore(OpsContext.Ctx c, MultipartFile upload) {
        c.requireManager();
        if (upload == null || upload.isEmpty()) throw OpsException.invalid("EMPTY_FILE", "Choose a backup file.");
        Path tmp = null;
        try {
            tmp = Files.createTempFile("files-restore", ".zip"); try (InputStream in = upload.getInputStream()) { Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            try (ZipFile zf = new ZipFile(tmp.toFile())) {
                if (zf.size() > MAX_ENTRIES) throw OpsException.invalid("INVALID_BACKUP", "The backup has too many entries.");
                ZipEntry me = zf.getEntry("manifest.json"); if (me == null || me.getSize() > 100L * 1024 * 1024) throw OpsException.invalid("INVALID_BACKUP", "This isn't a Prowosma file backup.");
                JsonNode man; try (InputStream in = zf.getInputStream(me)) { man = OM.readTree(in.readNBytes(100 * 1024 * 1024)); }
                if (!FORMAT.equals(man.path("format").asText())) throw OpsException.invalid("INVALID_BACKUP", "This isn't a Prowosma file backup, or it is from an incompatible version.");
                // 1. check every file against its checksum and size before creating anything
                Map<String, Long> sizes = new HashMap<>(); long total = 0;
                for (JsonNode f : man.path("files")) for (JsonNode v : f.path("versions")) {
                    if (v.path("missing").asBoolean()) continue; String sha = v.path("sha256").asText(); if (sizes.containsKey(sha)) continue;
                    ZipEntry e = zf.getEntry(safeEntry("blobs/" + sha)); if (e == null) throw OpsException.invalid("INVALID_BACKUP", "A file is missing from the backup: " + f.path("name").asText() + ".");
                    MessageDigest md = MessageDigest.getInstance("SHA-256"); long n = 0; try (InputStream in = zf.getInputStream(e)) { byte[] b = new byte[65536]; int r; while ((r = in.read(b)) > 0) { md.update(b, 0, r); n += r; } }
                    if (!HexFormat.of().formatHex(md.digest()).equals(sha)) throw OpsException.invalid("CHECKSUM_MISMATCH", "A file in the backup is damaged: " + f.path("name").asText() + ". Nothing was restored.");
                    sizes.put(sha, n); total += n;
                }
                if (files.usedBytes(c) + total > files.quotaBytes(c)) throw OpsException.conflict("QUOTA_EXCEEDED", "Restoring this backup would put the workspace over its file storage.");
                // 2. create a new folder tree
                String stamp = java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ');
                String rootName = "Restored " + stamp; for (int i = 2; mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("deleted").is(false).and("parentId").is(null).and("name").is(rootName)), FileFolder.class) && i < 50; i++) rootName = "Restored " + stamp + " (" + i + ")";
                FileFolder root = newFolder(c, null, rootName);
                Map<String, String> folderMap = new HashMap<>(); Map<String, JsonNode> byId = new HashMap<>(); for (JsonNode f : man.path("folders")) byId.put(f.path("id").asText(), f);
                for (String id : byId.keySet()) mapFolder(c, id, byId, folderMap, root.getId(), 0);
                // 3. files and versions
                Map<String, String> stored = new HashMap<>(); int nf = 0, nv = 0, skipped = 0;
                for (JsonNode f : man.path("files")) {
                    String parent = f.path("folderId").isNull() || f.path("folderId").asText().isEmpty() ? root.getId() : folderMap.getOrDefault(f.path("folderId").asText(), root.getId());
                    FileItem it = new FileItem(); it.setId(UUID.randomUUID().toString()); it.setOrganizationId(c.org()); it.setFolderId(parent); it.setName(uniqueName(c, parent, f.path("name").asText())); it.setDescription(txt(f, "description")); it.setCategory(txt(f, "category"));
                    List<String> tags = new ArrayList<>(); f.path("tags").forEach(t -> tags.add(t.asText())); it.setTags(tags); it.setCreatedBy(f.path("createdBy").asText(c.email())); it.setCreatedAt(Instant.now()); it.setUpdatedAt(Instant.now());
                    it.setLegalHold(f.path("legalHold").asBoolean()); it.setLegalHoldReason(txt(f, "legalHoldReason")); it.setRetainUntil(txt(f, "retainUntil")); it.setExpiresOn(txt(f, "expiresOn"));
                    for (JsonNode v : f.path("versions")) {
                        if (v.path("missing").asBoolean()) { skipped++; continue; }
                        String sha = v.path("sha256").asText(); String sn = stored.get(sha);
                        FileItem.Ver nv2 = new FileItem.Ver(); nv2.setNumber(it.getVersions().size() + 1);
                        if (sn == null) {
                            Path blob = Files.createTempFile("blob", ".bin");
                            try (InputStream in = zf.getInputStream(zf.getEntry("blobs/" + sha))) { Files.copy(in, blob, java.nio.file.StandardCopyOption.REPLACE_EXISTING); sn = storage.store(new MemoryFile(it.getName(), v.path("contentType").asText("application/octet-stream"), blob)); }
                            finally { Files.deleteIfExists(blob); }
                            stored.put(sha, sn);
                        }
                        nv2.setStoredName(sn); nv2.setSha256(sha); nv2.setSize(v.path("size").asLong()); nv2.setContentType(v.path("contentType").asText("application/octet-stream")); nv2.setUploadedBy(v.path("uploadedBy").asText(c.email())); nv2.setAt(Instant.now()); nv2.setNote(txt(v, "note"));
                        nv2.setTextStatus(FileText.supported(it.getName(), nv2.getContentType()) ? "PENDING" : "UNSUPPORTED"); it.getVersions().add(nv2); nv++;
                    }
                    if (it.getVersions().isEmpty()) { skipped++; continue; }
                    mongo.insert(it); nf++;
                }
                mongo.insert(new Document("organizationId", c.org()).append("kind", "RESTORE").append("by", c.email()).append("at", new Date()).append("folders", folderMap.size() + 1).append("files", nf).append("versions", nv).append("bytes", total).append("skipped", skipped).append("sourceOrganizationId", man.path("organizationId").asText()).append("rootFolderId", root.getId()), "file_backups");
                FileAudit.log(mongo, c, null, "BACKUP_RESTORED", nf + " file(s) into " + rootName);
                Map<String, Object> out = new LinkedHashMap<>(); out.put("folderId", root.getId()); out.put("folderName", rootName); out.put("folders", folderMap.size()); out.put("files", nf); out.put("versions", nv); out.put("skipped", skipped); out.put("bytes", total); return out;
            }
        } catch (ZipException e) { throw OpsException.invalid("INVALID_BACKUP", "That isn't a readable backup file.");
        } catch (IOException e) { throw OpsException.conflict("RESTORE_FAILED", e.getMessage() == null ? "The backup couldn't be restored." : e.getMessage()); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        finally { if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException ignored) { /* temp file */ } }
    }

    private static String txt(JsonNode n, String f) { JsonNode v = n.path(f); return v.isMissingNode() || v.isNull() || v.asText().isEmpty() ? null : v.asText(); }

    private FileFolder newFolder(OpsContext.Ctx c, String parent, String name) {
        FileFolder f = new FileFolder(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org()); f.setParentId(parent); f.setName(name.length() > 150 ? name.substring(0, 150) : name.replaceAll("[/\\\\\\p{Cntrl}]", "_")); f.setOwnerEmail(c.email()); f.setVisibility("PRIVATE"); f.setInherit(parent != null); f.setCreatedAt(Instant.now());
        return mongo.insert(f);
    }

    private String mapFolder(OpsContext.Ctx c, String id, Map<String, JsonNode> byId, Map<String, String> map, String rootId, int depth) {
        if (map.containsKey(id)) return map.get(id);
        JsonNode f = byId.get(id); if (f == null || depth > 60) return rootId;
        String p = f.path("parentId").isNull() || f.path("parentId").asText().isEmpty() ? rootId : mapFolder(c, f.path("parentId").asText(), byId, map, rootId, depth + 1);
        String name = f.path("name").asText("Folder");
        FileFolder nf = newFolder(c, p, uniqueFolder(c, p, name)); map.put(id, nf.getId()); return nf.getId();
    }

    private String uniqueFolder(OpsContext.Ctx c, String parent, String name) {
        String n = name; for (int i = 2; mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("deleted").is(false).and("parentId").is(parent).and("name").regex("^" + java.util.regex.Pattern.quote(n) + "$", "i")), FileFolder.class) && i < 100; i++) n = name + " (" + i + ")";
        return n;
    }

    private String uniqueName(OpsContext.Ctx c, String folder, String name) {
        String clean = name.replaceAll("[/\\\\\\p{Cntrl}]", "_"); if (clean.isBlank() || clean.equals(".") || clean.equals("..")) clean = "file";
        if (clean.length() > 150) clean = clean.substring(0, 150);
        String n = clean; String base = clean.contains(".") ? clean.substring(0, clean.lastIndexOf('.')) : clean, ext = clean.contains(".") ? clean.substring(clean.lastIndexOf('.')) : "";
        for (int i = 2; mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("deleted").is(false).and("folderId").is(folder).and("name").regex("^" + java.util.regex.Pattern.quote(n) + "$", "i")), FileItem.class) && i < 100; i++) n = base + " (" + i + ")" + ext;
        return n;
    }
}
