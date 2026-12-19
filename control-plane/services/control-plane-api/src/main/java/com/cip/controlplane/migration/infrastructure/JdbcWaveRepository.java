package com.cip.controlplane.migration.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.migration.application.WaveRepository;

/** {@code control.migration_waves} and {@code control.migration_wave_tenants} as {@code cp_app}. */
@Repository
class JdbcWaveRepository implements WaveRepository {

    private static final String WAVE_COLUMNS = "id, target_version, status, batch_size, parallelism, failure_threshold, "
            + "pause_reason, created_by, created_at, finished_at, checked_batch";

    private final JdbcClient jdbc;

    JdbcWaveRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Candidate> liveTenants() {
        return jdbc.sql("""
                SELECT t.id, v.version FROM control.tenants t
                JOIN control.tenant_schema_versions v ON v.tenant_id = t.id
                WHERE t.status IN ('ACTIVE', 'SUSPENDED')
                ORDER BY t.created_at, t.id
                """)
                .query((rs, n) -> new Candidate(rs.getObject("id", UUID.class), rs.getInt("version")))
                .list();
    }

    @Override
    public void create(WaveRow wave, List<Item> items) {
        jdbc.sql("""
                INSERT INTO control.migration_waves (id, target_version, status, batch_size, parallelism, failure_threshold,
                  created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(wave.id(), wave.targetVersion(), wave.status(), wave.batchSize(), wave.parallelism(),
                        wave.failureThreshold(), wave.createdBy(), utc(wave.createdAt()))
                .update();
        for (Item item : items) {
            jdbc.sql("INSERT INTO control.migration_wave_tenants (wave_id, tenant_id, batch, result) VALUES (?, ?, ?, 'PENDING')")
                    .params(wave.id(), item.tenantId(), item.batch())
                    .update();
        }
    }

    @Override
    public Optional<WaveRow> find(UUID id) {
        return jdbc.sql("SELECT " + WAVE_COLUMNS + " FROM control.migration_waves WHERE id = ?").param(id)
                .query(JdbcWaveRepository::wave).optional();
    }

    @Override
    public Optional<WaveRow> lockRunning() {
        return jdbc.sql("SELECT " + WAVE_COLUMNS + " FROM control.migration_waves WHERE status = 'RUNNING' FOR UPDATE SKIP LOCKED")
                .query(JdbcWaveRepository::wave).optional();
    }

    @Override
    public Optional<WaveRow> lockForUpdate(UUID id) {
        return jdbc.sql("SELECT " + WAVE_COLUMNS + " FROM control.migration_waves WHERE id = ? FOR UPDATE").param(id)
                .query(JdbcWaveRepository::wave).optional();
    }

    @Override
    public List<Item> items(UUID waveId) {
        return jdbc.sql("SELECT tenant_id, batch, job_id, result FROM control.migration_wave_tenants WHERE wave_id = ? ORDER BY batch, tenant_id")
                .param(waveId)
                .query((rs, n) -> new Item(rs.getObject("tenant_id", UUID.class), rs.getInt("batch"),
                        rs.getObject("job_id", UUID.class), rs.getString("result")))
                .list();
    }

    @Override
    public void setStatus(UUID waveId, String status, String pauseReason, Instant finishedAt) {
        jdbc.sql("UPDATE control.migration_waves SET status = ?, pause_reason = ?, finished_at = ? WHERE id = ?")
                .params(status, pauseReason, finishedAt == null ? null : utc(finishedAt), waveId)
                .update();
    }

    @Override
    public void setCheckedBatch(UUID waveId, int batch) {
        jdbc.sql("UPDATE control.migration_waves SET checked_batch = ? WHERE id = ?").params(batch, waveId).update();
    }

    @Override
    public void startItem(UUID waveId, UUID tenantId, UUID jobId) {
        jdbc.sql("UPDATE control.migration_wave_tenants SET job_id = ?, result = 'RUNNING' WHERE wave_id = ? AND tenant_id = ?")
                .params(jobId, waveId, tenantId).update();
    }

    @Override
    public void setItemResult(UUID waveId, UUID tenantId, String result) {
        jdbc.sql("UPDATE control.migration_wave_tenants SET result = ? WHERE wave_id = ? AND tenant_id = ?")
                .params(result, waveId, tenantId).update();
    }

    @Override
    public int pausedWaves() {
        return jdbc.sql("SELECT count(*) FROM control.migration_waves WHERE status = 'PAUSED'").query(Integer.class).single();
    }

    @Override
    public java.util.Map<Integer, Long> versionCounts() {
        java.util.Map<Integer, Long> counts = new java.util.TreeMap<>();
        jdbc.sql("SELECT version, count(*) AS n FROM control.tenant_schema_versions GROUP BY version")
                .query((rs, n) -> counts.put(rs.getInt("version"), rs.getLong("n"))).list();
        return counts;
    }

    @Override
    public boolean hasActiveWave() {
        return jdbc.sql("SELECT count(*) FROM control.migration_waves WHERE status IN ('RUNNING', 'PAUSED')")
                .query(Integer.class).single() > 0;
    }

    private static WaveRow wave(ResultSet rs, int n) throws SQLException {
        OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
        return new WaveRow(rs.getObject("id", UUID.class), rs.getInt("target_version"), rs.getString("status"),
                rs.getInt("batch_size"), rs.getInt("parallelism"), rs.getDouble("failure_threshold"),
                rs.getString("pause_reason"), rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), finished == null ? null : finished.toInstant(),
                rs.getInt("checked_batch"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
