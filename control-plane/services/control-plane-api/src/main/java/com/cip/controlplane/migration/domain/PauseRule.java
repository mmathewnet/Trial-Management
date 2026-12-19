package com.cip.controlplane.migration.domain;

/**
 * When a wave stops (FR-002-7, plan 002 D11): a failed canary always pauses; a batch whose failures exceed the
 * threshold pauses the wave if batches remain. A failure in the last batch completes the wave with the failed
 * tenants flagged, since pausing would protect no one (decided in task T07).
 */
public final class PauseRule {

    public static final int MIN_BATCH_SIZE = 1;
    public static final int MAX_BATCH_SIZE = 500;
    public static final int MIN_PARALLELISM = 1;
    public static final int MAX_PARALLELISM = 5;

    private PauseRule() {
    }

    /**
     * @param batch       0 for the canary
     * @param failed      failed tenants in the batch
     * @param total       tenants in the batch
     * @param threshold   for example 0.05; pause when {@code failed / total} is strictly greater
     * @param lastBatch   whether no batch follows
     */
    public static boolean shouldPause(int batch, int failed, int total, double threshold, boolean lastBatch) {
        if (total <= 0 || failed <= 0) {
            return false;
        }
        if (batch == 0) {
            return true;
        }
        return !lastBatch && (double) failed / total > threshold;
    }

    public static void checkLimits(int batchSize, int parallelism) {
        if (batchSize < MIN_BATCH_SIZE || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("batchSize must be 1-500");
        }
        if (parallelism < MIN_PARALLELISM || parallelism > MAX_PARALLELISM) {
            throw new IllegalArgumentException("parallelism must be 1-5");
        }
    }
}
