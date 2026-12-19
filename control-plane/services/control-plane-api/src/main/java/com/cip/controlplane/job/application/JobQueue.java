package com.cip.controlplane.job.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.job.domain.Job;
import com.cip.controlplane.job.domain.JobRepository;

/**
 * Enqueues background jobs in {@code control.jobs} (plan 001 D8). A job is enqueued only inside the caller's
 * transaction ({@link Propagation#MANDATORY}), so it exists if and only if the change that needs it commits. Its
 * step list is fixed now, from the job type's definition (plan 002 section 4).
 */
@Service
public class JobQueue {

    private final JobRepository repository;
    private final JobDefinitions definitions;
    private final Clock clock;

    public JobQueue(JobRepository repository, JobDefinitions definitions, Clock clock) {
        this.repository = repository;
        this.definitions = definitions;
        this.clock = clock;
    }

    /** Enqueues a job, ready to run now, and returns its id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(JobType type, UUID tenantId, Map<String, Object> payload) {
        return enqueue(type.name(), tenantId, payload);
    }

    /** As {@link #enqueue(JobType, UUID, Map)}, by type name. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(String type, UUID tenantId, Map<String, Object> payload) {
        Instant now = clock.instant();
        List<String> steps = definitions.find(type)
                .map(d -> d.steps().stream().map(StepHandler::name).toList())
                .orElse(List.of());
        Job job = Job.queued(UUID.randomUUID(), type, tenantId, payload, now, MDC.get("traceId"), steps);
        repository.add(job);
        return job.id();
    }
}
