package com.cip.controlplane.tenant.api;

import java.util.UUID;

/** Body of the 202 answer to a create (FR-001-4). */
public record CreateTenantResponse(UUID tenantId, UUID jobId, String status) {
}
