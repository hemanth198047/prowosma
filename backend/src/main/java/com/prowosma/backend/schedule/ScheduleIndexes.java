package com.prowosma.backend.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

@Component
public class ScheduleIndexes {
    private static final Logger log = LoggerFactory.getLogger(ScheduleIndexes.class);
    private final MongoTemplate mongo;
    public ScheduleIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private static Index on(boolean unique, String... fields) { Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC); return unique ? i.unique() : i; }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            mongo.indexOps("sch_hours").ensureIndex(on(false, "organizationId", "email"));
            mongo.indexOps("sch_sheets").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("sch_types").ensureIndex(on(true, "publicId"));
            mongo.indexOps("sch_bookings").ensureIndex(on(false, "organizationId", "subject", "start"));
            mongo.indexOps("sch_bookings").ensureIndex(on(false, "cancelTokenHash"));
            mongo.indexOps("sch_locks").ensureIndex(on(false, "bookingId"));
            mongo.indexOps("sch_resources").ensureIndex(on(false, "organizationId"));
        } catch (RuntimeException e) { log.warn("schedule indexes could not be created: {}", e.getClass().getSimpleName()); }
    }
}
