package com.cip.controlplane.job.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A background job (plan 001 section 5, plan 002 section 4). {@code steps} is the ordered step list fixed when the
 * job is created, so adding a step to a job type later does not change jobs already queued.
 */
public record Job(
        UUID id,
        String type,
        UUID tenantId,
        JobStatus status,
        Map<String, Object> payload,
        int attempts,
        Instant runAfter,
        Instant createdAt,
        String traceId,
        List<String> steps,
        String lockedBy,
        Instant leaseUntil,
        String lastError,
        Instant startedAt,
        Instant finishedAt) {

    public Job {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(runAfter, "runAfter");
        Objects.requireNonNull(createdAt, "createdAt");
        payload = Map.copyOf(payload);
        steps = List.copyOf(steps);
    }

    /** A new job, ready to run at {@code now}, with no attempts yet. */
    public static Job queued(UUID id, String type, UUID tenantId, Map<String, Object> payload, Instant now,
            String traceId, List<String> steps) {
        return new Job(id, type, tenantId, JobStatus.QUEUED, payload, 0, now, now, traceId, steps, null, null, null, null,
                null);
    }
}
