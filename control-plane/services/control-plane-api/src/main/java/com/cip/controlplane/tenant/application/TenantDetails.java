package com.cip.controlplane.tenant.application;

import java.time.Instant;
import java.util.UUID;

import com.cip.controlplane.job.application.JobSummary;

/**
 * A tenant as the Platform API shows it. Infrastructure names (schema, database role, realm) are deliberately
 * absent (plan section 9, root CLAUDE.md §7.2).
 *
 * @param currentJob the tenant's most recent job, or {@code null}
 * @param version    optimistic-lock version, the API's {@code ETag} (spec 010 plan D8)
 */
public record TenantDetails(UUID id, String slug, String displayName, String planCode, String status,
        String subdomain, String firstAdminEmail, Instant createdAt, Instant updatedAt, JobSummary currentJob,
        long version) {

    @Override
    public String toString() {
        return "TenantDetails[id=" + id + ", slug=" + slug + ", status=" + status + "]";
    }
}
