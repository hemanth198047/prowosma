package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Serializes changes to one workspace's reporting hierarchy. The lock is a document whose _id is the workspace id: a plain insert fails if somebody holds
 * it, and an expired lease is taken over with a conditional update. That works the same on a standalone mongod and without transactions.
 * Because every hierarchy write runs inside it, "check there is no loop, then write" can't interleave with another such write.
 */
@Component
public class HrHierarchyLock {
    private static final long LEASE_MS = 15_000, WAIT_MS = 5_000;
    private final MongoTemplate mongo;
    public HrHierarchyLock(MongoTemplate mongo) { this.mongo = mongo; }

    public <T> T run(String org, Supplier<T> work) {
        String me = UUID.randomUUID().toString();
        long give = System.currentTimeMillis() + WAIT_MS;
        while (!acquire(org, me)) {
            if (System.currentTimeMillis() > give) throw new HrException(HttpStatus.CONFLICT, "BUSY", "Someone else is changing the reporting structure right now. Try again in a moment.");
            try { Thread.sleep(15); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new HrException(HttpStatus.CONFLICT, "BUSY", "Interrupted."); }
        }
        try { return work.get(); }
        finally { mongo.remove(Query.query(Criteria.where("_id").is(org).and("owner").is(me)), HrLock.class); }
    }

    private boolean acquire(String org, String me) {
        long now = System.currentTimeMillis();
        HrLock l = new HrLock(); l.setId(org); l.setOrganizationId(org); l.setOwner(me); l.setUntilMs(now + LEASE_MS);
        try { mongo.insert(l); return true; } catch (DuplicateKeyException held) { /* fall through to takeover */ }
        HrLock took = mongo.findAndModify(Query.query(Criteria.where("_id").is(org).and("untilMs").lt(now)),
                new Update().set("owner", me).set("untilMs", now + LEASE_MS), FindAndModifyOptions.options().returnNew(true), HrLock.class);
        return took != null && me.equals(took.getOwner());
    }
}
