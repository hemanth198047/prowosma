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
    static final Pattern SENSITIVE = Pattern.compile("(?i)(password|passcode|secret|api[_-]?key|private[_-]?key|credential|totp|salt|signing[_-]?key|recovery|verifier|webhook|emailotp|^otp|^(key|fullkey|clientkey|secretkey|openkey|activekey)$|(token|tokenhash|keyhash|keyprefix)$)|(?-i:Enc$)");
    /** Collections about the platform itself, never part of one workspace's data. */
    static boolean skip(String name) { return name.startsWith("system.") || name.startsWith("platform_"); }

    /** Personal records that only the person may see (focus sessions, day plans): left out of the owner's export, but still removed when the workspace is erased. */
    static boolean personal(String name) { return name.equals("time_focus") || name.equals("time_focus_goals") || name.equals("time_dayplans"); }

    private final MongoTemplate mongo;
    private final FileStorageService storage;
    public TenantData(MongoTemplate mongo, FileStorageService storage) { this.mongo = mongo; this.storage = storage; }

    static Document filter(String org) {
        List<Document> or = new ArrayList<>(); for (String k : KEYS) or.add(new Document(k, org));
        or.add(new Document("_id", org));   // records that use the workspace id as their own id (for example the service-desk settings)
        return new Document("$or", or);
    }

    /** How many records of this workspace each collection holds. Collections with none are left out. */
    public Map<String, Long> counts(String org) {
        Map<String, Long> out = new TreeMap<>();
        for (String name : mongo.getDb().listCollectionNames()) {
            if (skip(name) || personal(name)) continue;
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

    /** Reasons a deletion must not go ahead yet. Empty when none. */
    public List<String> blockers(String org) {
        List<String> b = new ArrayList<>();
        if (mongo.getCollection("file_items").countDocuments(new Document("organizationId", org).append("legalHold", true)) > 0) b.add("LEGAL_HOLD");
        Document sub = mongo.getCollection("subscriptions").find(new Document("workspaceId", org)).first();
        if (sub != null && sub.getString("stripeSubscriptionId") != null && Set.of("active", "trialing", "past_due").contains(String.valueOf(sub.getString("status")))) b.add("ACTIVE_SUBSCRIPTION");
        return b;
    }

    /** Removes the workspace's records and stored library files. Returns what was removed. The caller has already checked every guard. */
    public Map<String, Object> erase(String org) {
        Map<String, Long> removed = new TreeMap<>(); long blobs = 0, blobFails = 0;
        try (MongoCursor<Document> cur = mongo.getCollection("file_items").find(filter(org)).iterator()) {
            while (cur.hasNext()) { Object vs = cur.next().get("versions"); if (vs instanceof List<?> l) for (Object o : l) if (o instanceof Document v && v.getString("storedName") != null) { try { storage.delete(v.getString("storedName")); blobs++; } catch (IOException | RuntimeException e) { blobFails++; } } }
        }
        // A person whose sign-in belongs to this workspace but who is also a member or owner of another one keeps their account and is moved to that other workspace.
        long kept = 0;
        for (Document u : mongo.getCollection("users").find(new Document("organizationId", org))) {
            String email = u.getString("email"); if (email == null) continue;
            String other = null;
            Document tm = mongo.getCollection("team_members").find(new Document("email", email).append("organizationId", new Document("$ne", org))).first();
            if (tm != null) other = tm.getString("organizationId");
            if (other == null) { Document w = mongo.getCollection("workspaces").find(new Document("ownerEmail", email).append("_id", new Document("$ne", org))).first(); if (w != null) other = w.getString("_id"); }
            if (other != null) { mongo.getCollection("users").updateOne(new Document("_id", u.get("_id")), new Document("$set", new Document("organizationId", other))); kept++; }
        }
        for (String name : mongo.getDb().listCollectionNames()) {
            if (skip(name)) continue;
            long n = mongo.getCollection(name).deleteMany(name.equals("workspaces") ? new Document("_id", org) : filter(org)).getDeletedCount();
            if (n > 0) removed.put(name, n);
        }
        Map<String, Object> r = new LinkedHashMap<>(); r.put("removed", removed); r.put("filesRemoved", blobs); r.put("filesNotRemoved", blobFails); r.put("peopleKeptInOtherWorkspaces", kept); return r;
    }
}
