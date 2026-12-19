package com.cip.controlplane.job.application;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;

import jakarta.annotation.PreDestroy;

/**
 * The job worker of this instance (FR-002-4, plan 002 section 3): polls {@code control.jobs}, claims as many jobs
 * as it has free threads, runs them on a bounded pool, and renews the leases of running jobs. No external queue.
 * Switched off with {@code cp.jobs.worker-enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "cp.jobs.worker-enabled", havingValue = "true", matchIfMissing = true)
public class JobWorker {

    private static final Logger LOG = LoggerFactory.getLogger(JobWorker.class);

    private final JobRepository repository;
    private final JobRunner runner;
    private final JobsProperties properties;
    private final Clock clock;
    private final String workerId;
    private final ExecutorService pool;
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();

    public JobWorker(JobRepository repository, JobRunner runner, JobsProperties properties, Clock clock) {
        this.repository = repository;
        this.runner = runner;
        this.properties = properties;
        this.clock = clock;
        this.workerId = hostName() + "-" + UUID.randomUUID().toString().substring(0, 8);
        this.pool = Executors.newFixedThreadPool(properties.parallelism(), Thread.ofPlatform().name("job-", 0).factory());
    }

    @Scheduled(fixedDelayString = "${cp.jobs.poll-interval:1s}")
    public void poll() {
        int free = properties.parallelism() - running.size();
        if (free <= 0) {
            return;
        }
        Instant now = clock.instant();
        List<Job> claimed = repository.claim(free, workerId, now, now.plus(properties.lease()));
        for (Job job : claimed) {
            running.add(job.id());
            pool.submit(() -> {
                try {
                    runner.run(job);
                } catch (RuntimeException e) {
                    LOG.error("Job {} stopped unexpectedly: {}", job.id(), ErrorRedactor.summary(e, List.of()));
                } finally {
                    running.remove(job.id());
                }
            });
        }
    }

    @Scheduled(fixedDelayString = "${cp.jobs.heartbeat:15s}")
    public void heartbeat() {
        if (!running.isEmpty()) {
            repository.renewLease(Set.copyOf(running), workerId, clock.instant().plus(properties.lease()));
        }
    }

    public String workerId() {
        return workerId;
    }

    @PreDestroy
    void stop() throws InterruptedException {
        pool.shutdown();
        if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
            pool.shutdownNow();
        }
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (java.io.IOException e) {
            return "worker";
        }
    }
}
