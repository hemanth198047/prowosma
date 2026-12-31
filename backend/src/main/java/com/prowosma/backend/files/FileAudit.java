package com.prowosma.backend.files;

import com.prowosma.backend.ops.OpsContext;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.*;

/** A small trail of the things done with the library beyond ordinary editing: indexing, conversion, backup, restore, approvals and acceptances. */
final class FileAudit {
    static final String COLLECTION = "file_audit";
    private FileAudit() {}

    static void log(MongoTemplate mongo, OpsContext.Ctx c, String fileId, String action, String detail) {
        mongo.insert(new Document("organizationId", c.org()).append("fileId", fileId).append("action", action).append("by", c.email()).append("detail", detail).append("at", new Date()), COLLECTION);
    }

    static List<Map<String, Object>> list(MongoTemplate mongo, OpsContext.Ctx c, String fileId) {
        Criteria cr = Criteria.where("organizationId").is(c.org()); if (fileId != null && !fileId.isBlank()) cr = cr.and("fileId").is(fileId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "at")).limit(200), Document.class, COLLECTION)) out.add(new LinkedHashMap<>(Map.of("action", d.getString("action"), "by", d.getString("by"), "at", d.getDate("at").toInstant().toString(), "fileId", d.getString("fileId") == null ? "" : d.getString("fileId"), "detail", d.getString("detail") == null ? "" : d.getString("detail"))));
        return out;
    }
}
