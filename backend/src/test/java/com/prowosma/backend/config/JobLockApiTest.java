package com.prowosma.backend.config;

import com.prowosma.backend.ProwosmaTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.support.ScheduledMethodRunnable;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Two server instances (two JobLock objects on the same database) never run the same scheduled job at once. */
class JobLockApiTest extends ProwosmaTestBase {
    @Autowired MongoTemplate mongo;

    @BeforeEach void clean() { mongo.remove(new Query(), "job_locks"); }

    public void job() {}

    @Test void onlyOneInstanceHoldsALockUntilItIsReleasedOrExpires() throws Exception {
        JobLock a = new JobLock(mongo), b = new JobLock(mongo);
        assertThat(a.instance()).isNotEqualTo(b.instance());
        assertThat(a.tryAcquire("x.job", Duration.ofMinutes(5))).isTrue();
        assertThat(b.tryAcquire("x.job", Duration.ofMinutes(5))).as("held by the other instance").isFalse();
        assertThat(a.tryAcquire("x.job", Duration.ofMinutes(5))).as("not re-entrant while held").isFalse();
        assertThat(b.tryAcquire("y.job", Duration.ofMinutes(5))).as("another job is independent").isTrue();
        b.release("x.job", Duration.ZERO);                                    // not the holder: no effect
        assertThat(b.tryAcquire("x.job", Duration.ofMinutes(5))).isFalse();
        a.release("x.job", Duration.ZERO);
        assertThat(b.tryAcquire("x.job", Duration.ofMinutes(5))).isTrue();
        // a holder that dies: the lease runs out
        assertThat(a.tryAcquire("z.job", Duration.ofMillis(50))).isTrue();
        Thread.sleep(120);
        assertThat(b.tryAcquire("z.job", Duration.ofMinutes(5))).isTrue();
    }

    @Test void exactlyOneOfManyRacingInstancesWins() throws Exception {
        java.util.List<JobLock> all = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) all.add(new JobLock(mongo));
        AtomicInteger won = new AtomicInteger();
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> ts = new java.util.ArrayList<>();
        for (JobLock l : all) { Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } if (l.tryAcquire("race.job", Duration.ofMinutes(5))) won.incrementAndGet(); }); t.start(); ts.add(t); }
        go.countDown();
        for (Thread t : ts) t.join();
        assertThat(won.get()).isEqualTo(1);
    }

    @Test void theSchedulerRunsAScheduledMethodOnlyWhereItGetsTheLock() throws Exception {
        JobLock other = new JobLock(mongo), mine = new JobLock(mongo);
        SchedulerConfig.LockingScheduler s = new SchedulerConfig.LockingScheduler(mine, Duration.ofMinutes(5), Duration.ofSeconds(30));
        AtomicInteger ran = new AtomicInteger();
        Runnable raw = new ScheduledMethodRunnable(this, JobLockApiTest.class.getMethod("job")) { @Override public void run() { ran.incrementAndGet(); } };
        String name = "JobLockApiTest.job";
        assertThat(other.tryAcquire(name, Duration.ofMinutes(5))).isTrue();
        s.guard(raw, false).run();
        assertThat(ran.get()).as("another instance is running it").isZero();
        other.release(name, Duration.ZERO);
        s.guard(raw, false).run();
        assertThat(ran.get()).isEqualTo(1);
        assertThat(other.tryAcquire(name, Duration.ofMinutes(5))).as("a fixed-delay job lets go when it finishes").isTrue();
        other.release(name, Duration.ZERO);
        s.guard(raw, true).run();                                             // a cron job keeps the lock briefly after finishing
        assertThat(ran.get()).isEqualTo(2);
        assertThat(other.tryAcquire(name, Duration.ofMinutes(5))).as("a second instance a few seconds late skips the same run").isFalse();
        // an ordinary task (not a @Scheduled method) is not locked
        AtomicInteger plain = new AtomicInteger();
        s.guard(plain::incrementAndGet, true).run();
        assertThat(plain.get()).isEqualTo(1);
        // a job that throws still lets go
        Runnable boom = new ScheduledMethodRunnable(this, JobLockApiTest.class.getMethod("job")) { @Override public void run() { throw new IllegalStateException("x"); } };
        other.release(name, Duration.ZERO);
        mongo.remove(new Query(), "job_locks");
        try { s.guard(boom, false).run(); } catch (IllegalStateException expected) { /* surfaced to the scheduler as before */ }
        assertThat(other.tryAcquire(name, Duration.ofMinutes(5))).isTrue();
    }

    @Autowired io.micrometer.core.instrument.MeterRegistry meters;

    @Test void everyRealDatabaseCommandIsTimedByCollectionAndCommandWithoutAnyValues() {
        mongo.find(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("organizationId").is("secret-org-xyz")), org.bson.Document.class, "perf_probe");
        var t = meters.find("prowosma.mongo.command").tag("collection", "perf_probe").tag("command", "find").timer();
        assertThat(t).as("the driver reported the command to the listener").isNotNull();
        assertThat(t.count()).isGreaterThanOrEqualTo(1);
        assertThat(meters.getMeters().stream().map(m -> m.getId().toString()).toList().toString()).doesNotContain("secret-org-xyz");
    }
}
