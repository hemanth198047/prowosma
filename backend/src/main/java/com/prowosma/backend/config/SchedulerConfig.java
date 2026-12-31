package com.prowosma.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;

@Configuration
public class SchedulerConfig {
    @Bean
    public JobLock jobLock(MongoTemplate mongo) { return new JobLock(mongo); }

    @Bean
    public TaskScheduler taskScheduler(JobLock lock, @Value("${app.jobs.lock-enabled:true}") boolean enabled,
                                       @Value("${app.jobs.lock-lease-ms:600000}") long leaseMs,
                                       @Value("${app.jobs.cron-hold-ms:60000}") long cronHoldMs) {
        LockingScheduler scheduler = new LockingScheduler(enabled ? lock : null, Duration.ofMillis(leaseMs), Duration.ofMillis(cronHoldMs));
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("prowosma-scheduler-");
        scheduler.initialize();
        return scheduler;
    }

    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }

    /**
     * The shared 4-thread scheduler. Every {@code @Scheduled} method is run under a {@link JobLock}, so two instances never run the same
     * job at once. Cron jobs keep their lock for a short hold after finishing so that a second instance whose clock is a little behind
     * does not run the same minute again; fixed-delay jobs let go as soon as they finish. Other tasks pass straight through.
     */
    static final class LockingScheduler extends ThreadPoolTaskScheduler {
        private static final Logger log = LoggerFactory.getLogger(LockingScheduler.class);
        private final JobLock lock;
        private final Duration lease, cronHold;

        LockingScheduler(JobLock lock, Duration lease, Duration cronHold) { this.lock = lock; this.lease = lease; this.cronHold = cronHold; }

        static String nameOf(Runnable r) {
            return r instanceof ScheduledMethodRunnable m ? m.getMethod().getDeclaringClass().getSimpleName() + "." + m.getMethod().getName() : null;
        }

        Runnable guard(Runnable task, boolean cron) {
            String name = nameOf(task);
            if (lock == null || name == null) return task;
            return () -> {
                if (!lock.tryAcquire(name, lease)) { log.debug("Job {} is running on another instance; skipped here", name); return; }
                try { task.run(); }
                finally { lock.release(name, cron ? cronHold : Duration.ZERO); }
            };
        }

        @Override public ScheduledFuture<?> schedule(Runnable task, Trigger trigger) { return super.schedule(guard(task, true), trigger); }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Instant start, Duration period) { return super.scheduleAtFixedRate(guard(task, false), start, period); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Instant start, Duration delay) { return super.scheduleWithFixedDelay(guard(task, false), start, delay); }
    }
}
