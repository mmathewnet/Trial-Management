package com.cip.controlplane.tenant.application;

import java.util.UUID;

/**
 * A tenant as the internal directory shows it to the data plane (ADR-010). The only view that carries
 * infrastructure names, and only for service credentials with {@code directory:read}.
 */
public record DirectoryEntry(UUID tenantId, String slug, String status, String schemaName, String dbRole,
        String realmName) {
}
