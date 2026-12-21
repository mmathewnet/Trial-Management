package com.cip.controlplane.job.application;

import java.time.Instant;
import java.util.UUID;

/** A job in the job list (spec 010 D7): as {@link JobDetails} without steps. {@code lastError} is already redacted. */
public record JobListItem(UUID id, String type, UUID tenantId, String status, int attempts, Instant createdAt,
        Instant startedAt, Instant finishedAt, String lastError) {
}
