package com.cip.controlplane.provisioning.application;

import java.util.Optional;
import java.util.UUID;

/**
 * The schema version of each tenant (FR-002-6, FR-002-7, FR-002-9). Written by provisioning (first version) and by
 * the migration runner; {@code MIGRATION_FAILED} is a flag, not a tenant lifecycle state.
 */
public interface TenantSchemaVersions {

    record SchemaVersion(UUID tenantId, int version, String status, String lastError, UUID waveId) {
    }

    Optional<SchemaVersion> find(UUID tenantId);

    /** Records that the tenant's schema is now at {@code version}, status {@code CURRENT}. */
    void recordCurrent(UUID tenantId, int version, UUID waveId);

    void markMigrating(UUID tenantId, UUID waveId);

    /** The tenant stays on its previous version, flagged for operators (plan 002 D10). */
    void markFailed(UUID tenantId, String redactedError);
}
