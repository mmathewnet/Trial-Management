package com.cip.controlplane.tenant.application;

import java.util.UUID;

/** Result of creating a tenant: the tenant, its provisioning job and its status (FR-001-4). */
public record CreatedTenant(UUID tenantId, UUID jobId, String status) {
}
