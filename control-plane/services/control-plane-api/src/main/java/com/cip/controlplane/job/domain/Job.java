package com.cip.controlplane.job.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A background job (plan section 5). Spec 002 adds the transitions a worker makes. */
public record Job(
        UUID id,
        String type,
        UUID tenantId,
        JobStatus status,
        Map<String, Object> payload,
        int attempts,
        Instant runAfter,
        Instant createdAt,
        String traceId) {

    public Job {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(runAfter, "runAfter");
        Objects.requireNonNull(createdAt, "createdAt");
        payload = Map.copyOf(payload);
    }

    /** A new job, ready to run at {@code now}, with no attempts yet. */
    public static Job queued(UUID id, String type, UUID tenantId, Map<String, Object> payload, Instant now,
            String traceId) {
        return new Job(id, type, tenantId, JobStatus.QUEUED, payload, 0, now, now, traceId);
    }
}
