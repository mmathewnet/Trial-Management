package com.cip.controlplane.provisioning.infrastructure;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.provisioning.application.TenantSchemaVersions;

/** {@code control.tenant_schema_versions} as {@code cp_app}, bound parameters only. */
@Repository
class JdbcTenantSchemaVersions implements TenantSchemaVersions {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcTenantSchemaVersions(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Optional<SchemaVersion> find(UUID tenantId) {
        return jdbc.sql("SELECT tenant_id, version, status, last_error, wave_id FROM control.tenant_schema_versions WHERE tenant_id = ?")
                .param(tenantId)
                .query((rs, n) -> new SchemaVersion(rs.getObject("tenant_id", UUID.class), rs.getInt("version"),
                        rs.getString("status"), rs.getString("last_error"), rs.getObject("wave_id", UUID.class)))
                .optional();
    }

    @Override
    public void recordCurrent(UUID tenantId, int version, UUID waveId) {
        jdbc.sql("""
                INSERT INTO control.tenant_schema_versions (tenant_id, version, status, applied_at, last_error, wave_id)
                VALUES (?, ?, 'CURRENT', ?, NULL, ?)
                ON CONFLICT (tenant_id) DO UPDATE
                SET version = excluded.version, status = 'CURRENT', applied_at = excluded.applied_at, last_error = NULL,
                    wave_id = excluded.wave_id
                """)
                .params(tenantId, version, now(), waveId)
                .update();
    }

    @Override
    public void markMigrating(UUID tenantId, UUID waveId) {
        jdbc.sql("UPDATE control.tenant_schema_versions SET status = 'MIGRATING', wave_id = ? WHERE tenant_id = ?")
                .params(waveId, tenantId).update();
    }

    @Override
    public void markFailed(UUID tenantId, String redactedError) {
        jdbc.sql("UPDATE control.tenant_schema_versions SET status = 'MIGRATION_FAILED', last_error = ? WHERE tenant_id = ?")
                .params(redactedError, tenantId).update();
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
