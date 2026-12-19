package com.cip.controlplane.job.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;

/**
 * Enqueues background jobs in {@code control.jobs} (plan D8). A job is enqueued only inside the caller's
 * transaction ({@link Propagation#MANDATORY}), so it exists if and only if the change that needs it commits.
 * The worker that runs jobs comes with spec 002 (FR-002-4).
 */
@Service
public class JobQueue {

    private final JobRepository repository;
    private final Clock clock;

    public JobQueue(JobRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Enqueues a job, ready to run now, and returns its id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(JobType type, UUID tenantId, Map<String, Object> payload) {
        Instant now = clock.instant();
        Job job = Job.queued(UUID.randomUUID(), type.name(), tenantId, payload, now, MDC.get("trace_id"));
        repository.add(job);
        return job.id();
    }
}
