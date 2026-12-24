package com.prowosma.backend.platform;

import com.mongodb.client.MongoCursor;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.FileStorageService;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Everything one workspace owns, found by the workspace key on each record (organizationId, workspaceId, orgId or tenantId). Two uses:
 * a streamed export for the workspace owner, and a counted, guarded deletion for the platform owners.
 * Fields that hold credentials are left out of an export by name (see {@link #SENSITIVE}); the list is a safeguard, not a guarantee.
 * Not covered: files kept outside the file library (task attachments, meeting recordings), and records that carry no workspace key.
 */
@Service
public class TenantData {
    static final List<String> KEYS = List.of("organizationId", "workspaceId", "orgId", "tenantId");
    /** Names of fields that are never exported: passwords, secrets, API keys, tokens and their hashes, TOTP and salts. */
    static final Pattern SENSITIVE = Pattern.compile("(?i)(password|secret|apikey|privatekey|credential|passcode|totp|salt|signingkey)|(token|tokenhash)$");
    /** Collections about the platform itself, never part of one workspace's data. */
    static boolean skip(String name) { return name.startsWith("system.") || name.startsWith("platform_"); }

    private final MongoTemplate mongo;
    private final FileStorageService storage;
    public TenantData(MongoTemplate mongo, FileStorageService storage) { this.mongo = mongo; this.storage = storage; }

    static Document filter(String org) {
        List<Document> or = new ArrayList<>(); for (String k : KEYS) or.add(new Document(k, org));
        return new Document("$or", or);
    }

    /** How many records of this workspace each collection holds. Collections with none are left out. */
    public Map<String, Long> counts(String org) {
        Map<String, Long> out = new TreeMap<>();
        for (String name : mongo.getDb().listCollectionNames()) {
            if (skip(name)) continue;
            long n = mongo.getCollection(name).countDocuments(name.equals("workspaces") ? new Document("_id", org) : filter(org));
            if (n > 0) out.put(name, n);
        }
        return out;
    }

    static Object clean(Object v) {
        if (v instanceof Document d) { Document o = new Document(); for (var e : d.entrySet()) if (!SENSITIVE.matcher(e.getKey()).find()) o.put(e.getKey(), clean(e.getValue())); return o; }
        if (v instanceof List<?> l) { List<Object> o = new ArrayList<>(); for (Object x : l) o.add(clean(x)); return o; }
        return v;
    }

    /** Streams a zip: one JSON-lines file per collection, the stored files of the file library, and a manifest. Nothing is held in memory beyond one record. */
    public void export(String org, OutputStream out) throws IOException {
        JsonWriterSettings js = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();
        Map<String, Long> written = new TreeMap<>(); long fileCount = 0, fileMissing = 0;
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (String name : counts(org).keySet()) {
                Document f = name.equals("workspaces") ? new Document("_id", org) : filter(org);
                long n = 0; z.putNextEntry(new ZipEntry("data/" + name + ".jsonl"));
                try (MongoCursor<Document> cur = mongo.getCollection(name).find(f).iterator()) {
                    while (cur.hasNext()) { z.write(((Document) clean(cur.next())).toJson(js).getBytes(StandardCharsets.UTF_8)); z.write('\n'); n++; }
                }
                z.closeEntry(); written.put(name, n);
            }
            try (MongoCursor<Document> cur = mongo.getCollection("file_items").find(filter(org)).iterator()) {
                while (cur.hasNext()) {
                    Document item = cur.next(); Object vs = item.get("versions");
                    if (vs instanceof List<?> l) for (Object o : l) if (o instanceof Document v && v.getString("storedName") != null) {
                        try (InputStream in = storage.openStream(v.getString("storedName"))) { z.putNextEntry(new ZipEntry("files/" + v.getString("storedName"))); in.transferTo(z); z.closeEntry(); fileCount++; }
                        catch (IOException | RuntimeException e) { fileMissing++; }
                    }
                }
            }
            Document m = new Document("workspaceId", org).append("exportedAt", new Date()).append("records", new Document(new LinkedHashMap<>(written)))
                    .append("files", fileCount).append("filesMissing", fileMissing)
                    .append("note", "Credentials, secrets, API keys and tokens are left out by field name. Files outside the file library and records without a workspace key are not included.");
            z.putNextEntry(new ZipEntry("manifest.json")); z.write(m.toJson(JsonWriterSettings.builder().indent(true).build()).getBytes(StandardCharsets.UTF_8)); z.closeEntry();
        }
    }

    /** Removes the workspace's records and stored library files. Returns what was removed. The caller has already checked every guard. */
    public Map<String, Object> erase(String org) {
        Map<String, Long> removed = new TreeMap<>(); long blobs = 0, blobFails = 0;
        try (MongoCursor<Document> cur = mongo.getCollection("file_items").find(filter(org)).iterator()) {
            while (cur.hasNext()) { Object vs = cur.next().get("versions"); if (vs instanceof List<?> l) for (Object o : l) if (o instanceof Document v && v.getString("storedName") != null) { try { storage.delete(v.getString("storedName")); blobs++; } catch (IOException | RuntimeException e) { blobFails++; } } }
        }
        for (String name : mongo.getDb().listCollectionNames()) {
            if (skip(name)) continue;
            long n = mongo.getCollection(name).deleteMany(name.equals("workspaces") ? new Document("_id", org) : filter(org)).getDeletedCount();
            if (n > 0) removed.put(name, n);
        }
        Map<String, Object> r = new LinkedHashMap<>(); r.put("removed", removed); r.put("filesRemoved", blobs); r.put("filesNotRemoved", blobFails); return r;
    }
}
