package com.cip.controlplane.migration.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Waves, their tenants and tenant selection (plan 002 section 5). */
public interface WaveRepository {

    record Candidate(UUID tenantId, int version) {
    }

    record WaveRow(UUID id, int targetVersion, String status, int batchSize, int parallelism, double failureThreshold,
            String pauseReason, String createdBy, Instant createdAt, Instant finishedAt, int checkedBatch) {
    }

    record Item(UUID tenantId, int batch, UUID jobId, String result) {
    }

    /** Provisioned {@code ACTIVE} and {@code SUSPENDED} tenants with their schema version, oldest first. */
    List<Candidate> liveTenants();

    /** Creates the wave and its tenants; throws {@code DuplicateKeyException} if a wave is running or paused. */
    void create(WaveRow wave, List<Item> items);

    Optional<WaveRow> find(UUID id);

    /** The running wave, locked; empty if none or another instance holds it. */
    Optional<WaveRow> lockRunning();

    Optional<WaveRow> lockForUpdate(UUID id);

    List<Item> items(UUID waveId);

    void setStatus(UUID waveId, String status, String pauseReason, Instant finishedAt);

    /** Records that the pause rule has judged {@code batch}. */
    void setCheckedBatch(UUID waveId, int batch);

    void startItem(UUID waveId, UUID tenantId, UUID jobId);

    void setItemResult(UUID waveId, UUID tenantId, String result);

    int pausedWaves();

    /** Tenants per schema version. */
    java.util.Map<Integer, Long> versionCounts();

    /** Whether a wave is running or paused. */
    boolean hasActiveWave();
}
