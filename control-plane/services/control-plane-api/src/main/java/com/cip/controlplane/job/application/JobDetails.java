package com.cip.controlplane.job.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A job as the API shows it (plan 002 section 7): its steps in order, attempts, times and redacted errors (D13).
 * No payload: it may hold internal data.
 */
public record JobDetails(UUID id, String type, UUID tenantId, String status, int attempts, Instant createdAt,
        Instant startedAt, Instant finishedAt, String lastError, String traceId, List<Step> steps) {

    public record Step(String name, int position, String status, int attempts, String error, Instant startedAt,
            Instant finishedAt) {
    }
}
