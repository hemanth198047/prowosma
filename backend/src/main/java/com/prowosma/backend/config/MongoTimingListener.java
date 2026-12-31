package com.prowosma.backend.config;

import com.mongodb.event.CommandFailedEvent;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.mongodb.event.CommandSucceededEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.bson.BsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Measures every database command so slow queries can be found from real use instead of guessed: a timer
 * {@code prowosma.mongo.command} tagged with the command and collection (never a workspace or a filter value), and a warning
 * log line (command, collection, milliseconds only) for commands slower than {@code app.perf.slow-mongo-ms}.
 */
public class MongoTimingListener implements CommandListener {
    private static final Logger log = LoggerFactory.getLogger(MongoTimingListener.class);
    /** Commands whose first field is the collection name. */
    private static final Set<String> ON_COLLECTION = Set.of("find", "aggregate", "count", "distinct", "insert", "update", "delete", "findAndModify", "createIndexes");
    private final Supplier<MeterRegistry> registry;
    private final long slowMs;
    private final ConcurrentHashMap<Integer, String> collections = new ConcurrentHashMap<>();

    public MongoTimingListener(Supplier<MeterRegistry> registry, long slowMs) { this.registry = registry; this.slowMs = slowMs; }

    @Override public void commandStarted(CommandStartedEvent e) {
        if (!ON_COLLECTION.contains(e.getCommandName())) return;
        BsonValue v = e.getCommand().get(e.getCommandName());
        if (v != null && v.isString()) collections.put(e.getRequestId(), v.asString().getValue());
    }

    @Override public void commandSucceeded(CommandSucceededEvent e) { done(e.getRequestId(), e.getCommandName(), e.getElapsedTime(TimeUnit.MILLISECONDS), "ok"); }

    @Override public void commandFailed(CommandFailedEvent e) { done(e.getRequestId(), e.getCommandName(), e.getElapsedTime(TimeUnit.MILLISECONDS), "failed"); }

    private void done(int requestId, String command, long ms, String outcome) {
        String collection = collections.remove(requestId);
        if (collection == null) return;                    // not a data command (handshake, ping, ...)
        try {
            MeterRegistry r = registry.get();
            if (r != null) Timer.builder("prowosma.mongo.command").tag("command", command).tag("collection", collection).tag("outcome", outcome)
                    .publishPercentileHistogram().register(r).record(Duration.ofMillis(ms));
        } catch (RuntimeException ignored) { /* measuring must never break a query */ }
        if (ms >= slowMs) log.warn("Slow database command: {} on {} took {} ms ({})", command, collection, ms, outcome);
    }
}
