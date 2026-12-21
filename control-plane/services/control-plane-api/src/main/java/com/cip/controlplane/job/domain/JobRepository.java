package com.cip.controlplane.job.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Store of background jobs and their steps (plan 001 D8, plan 002 sections 3 and 5). */
public interface JobRepository {

    /** Inserts the job and one {@code PENDING} row per step. */
    void add(Job job);

    Optional<Job> findById(UUID id);

    /** The tenant's most recently created job. */
    Optional<Job> findLatestForTenant(UUID tenantId);

    /** Jobs newest first (created_at, id descending), filtered, after the keyset position if given (spec 010 D7). */
    List<Job> search(JobSearch search);

    /**
     * Claims up to {@code max} jobs atomically with {@code FOR UPDATE SKIP LOCKED}: queued jobs whose
     * {@code run_after} has passed, and running jobs whose lease expired (their worker died). Each claimed job
     * becomes {@code RUNNING}, held by {@code worker} until {@code leaseUntil}.
     */
    List<Job> claim(int max, String worker, Instant now, Instant leaseUntil);

    /** Extends the lease of the given jobs, if still held by {@code worker}. */
    void renewLease(Collection<UUID> jobIds, String worker, Instant leaseUntil);

    List<JobStep> findSteps(UUID jobId);

    /** Marks a step {@code RUNNING} and counts the attempt. */
    void startStep(UUID jobId, String step, Instant now);

    /** Records the step's outcome; {@code note} (a redacted error or a skip reason) replaces the stored one if not null. */
    void finishStep(UUID jobId, String step, StepStatus status, String note, Instant now);

    /** Records the trace of the job's current run (FR-008-6). */
    void setTraceId(UUID jobId, String traceId);

    /** Reads the job and locks its row for the rest of the transaction (retry). */
    Optional<Job> lockForRetry(UUID id);

    /**
     * Puts a failed job back in the queue: its failed (or interrupted) steps become {@code PENDING}; finished steps
     * stay finished, so the job resumes at the step that failed (FR-002-2).
     *
     * @throws org.springframework.dao.DuplicateKeyException if the tenant already has a queued or running job
     */
    void requeue(UUID id, Instant now);

    /** Ends the job ({@code SUCCEEDED} or {@code FAILED}) and releases its lease. */
    void finishJob(UUID jobId, JobStatus status, String lastError, Instant now);
}
