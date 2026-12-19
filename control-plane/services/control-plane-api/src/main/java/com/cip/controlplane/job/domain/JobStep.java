package com.cip.controlplane.job.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One step of a job as recorded (FR-002-2). {@code error} holds the redacted error of a failed attempt, or the
 * reason of a skipped step (plan 002 D13, D1).
 */
public record JobStep(UUID jobId, String name, int position, StepStatus status, int attempts, String error,
        Instant startedAt, Instant finishedAt) {
}
