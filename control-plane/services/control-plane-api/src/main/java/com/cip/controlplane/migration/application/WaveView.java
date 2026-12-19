package com.cip.controlplane.migration.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A migration wave as the API shows it, with counts per batch (plan 002 section 7). */
public record WaveView(UUID id, int targetVersion, String status, int batchSize, int parallelism,
        double failureThreshold, String pauseReason, String createdBy, Instant createdAt, Instant finishedAt,
        List<Batch> batches) {

    /** Batch 0 is the canary. */
    public record Batch(int batch, int total, int pending, int running, int succeeded, int failed) {
    }
}
