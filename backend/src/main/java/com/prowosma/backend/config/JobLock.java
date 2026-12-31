package com.prowosma.backend.config;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * A lock shared through MongoDB so that when the app runs on more than one server instance a scheduled job runs on only one of them
 * at a time. One document per job in {@code job_locks}. A lock is leased for a limited time, so a server that dies while holding it
 * does not block the job for ever. The lease is NOT renewed: a job that runs longer than the lease can be started a second time
 * by another instance (see KNOWN_ISSUES KI-154).
 */
public class JobLock {
    private static final Logger log = LoggerFactory.getLogger(JobLock.class);
    static final String COLLECTION = "job_locks";
    private final MongoTemplate mongo;
    private final String instance = UUID.randomUUID().toString().substring(0, 8);

    public JobLock(MongoTemplate mongo) { this.mongo = mongo; }

    public String instance() { return instance; }

    /** True when this instance now holds the lock on {@code name} until {@code now + lease}. */
    public boolean tryAcquire(String name, Duration lease) {
        Instant now = Instant.now();
        try {
            Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is(name).and("until").lte(Date.from(now))),
                    new Update().set("holder", instance).set("startedAt", Date.from(now)).set("until", Date.from(now.plus(lease))),
                    FindAndModifyOptions.options().upsert(true).returnNew(true), Document.class, COLLECTION);
            return d != null && instance.equals(d.getString("holder"));
        } catch (DuplicateKeyException held) {
            return false;                       // another instance holds an unexpired lease
        } catch (RuntimeException e) {
            log.warn("Job lock for {} could not be taken ({}); the job is skipped this time", name, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Lets go of the lock after {@code hold} from now (zero = at once); only the holder can do this. */
    public void release(String name, Duration hold) {
        try {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(name).and("holder").is(instance)),
                    new Update().set("until", Date.from(Instant.now().plus(hold))), COLLECTION);
        } catch (RuntimeException e) {
            log.warn("Job lock for {} could not be released ({}); it expires on its own", name, e.getClass().getSimpleName());
        }
    }
}
