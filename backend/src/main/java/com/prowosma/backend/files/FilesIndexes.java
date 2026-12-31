package com.prowosma.backend.files;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

@Component
public class FilesIndexes {
    private static final Logger log = LoggerFactory.getLogger(FilesIndexes.class);
    private final MongoTemplate mongo;
    public FilesIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private static Index on(boolean unique, String... fields) { Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC); return unique ? i.unique() : i; }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            mongo.indexOps("file_folders").ensureIndex(on(false, "organizationId", "parentId"));
            mongo.indexOps("file_items").ensureIndex(on(false, "organizationId", "folderId", "deleted"));
            mongo.indexOps("file_items").ensureIndex(on(false, "organizationId", "versions.sha256"));
            mongo.indexOps("file_items").ensureIndex(on(false, "versions.textStatus"));
            mongo.indexOps("file_approvals").ensureIndex(on(false, "organizationId", "fileId", "status"));
            mongo.indexOps("file_approvals").ensureIndex(on(false, "organizationId", "status", "responders.email"));
            mongo.indexOps("file_audit").ensureIndex(on(false, "organizationId", "at"));
            mongo.indexOps("file_backups").ensureIndex(on(false, "organizationId", "at"));
            mongo.indexOps("file_shares").ensureIndex(on(true, "tokenHash"));
            mongo.indexOps("file_shares").ensureIndex(on(false, "organizationId", "fileId"));
        } catch (RuntimeException e) { log.warn("file indexes could not be created: {}", e.getClass().getSimpleName()); }
    }
}
