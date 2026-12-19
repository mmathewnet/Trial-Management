package com.cip.controlplane.directory.client;

import java.util.UUID;

/**
 * A tenant as the directory reports it (ADR-010): its status and where its data lives.
 *
 * @param status {@code REQUESTED}, {@code PROVISIONING}, {@code ACTIVE}, {@code SUSPENDED} or {@code FAILED}
 */
public record TenantEntry(UUID tenantId, String slug, String status, String schemaName, String dbRole,
        String realmName) {

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    /** Suspended tenants are read-only (spec 001 FR-001-5). */
    public boolean isSuspended() {
        return "SUSPENDED".equals(status);
    }
}
