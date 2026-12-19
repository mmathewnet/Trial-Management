package com.cip.controlplane.tenant.api;

import java.time.Instant;
import java.util.UUID;

/** Tenant detail (plan section 9). The admin email appears here only, never in lists. */
public record TenantDetailResponse(UUID id, String slug, String displayName, String planCode, String status,
        String subdomain, String firstAdminEmail, Instant createdAt, Instant updatedAt, CurrentJob currentJob) {

    public record CurrentJob(UUID id, String type, String status) {
    }

    @Override
    public String toString() {
        return "TenantDetailResponse[id=" + id + ", slug=" + slug + ", status=" + status + "]";
    }
}
