package com.cip.controlplane.tenant.application;

import java.time.Instant;
import java.util.UUID;

/** A tenant in a list: no admin email and no infrastructure names (plan section 9, TS-001-34). */
public record TenantSummary(UUID id, String slug, String displayName, String planCode, String status,
        String subdomain, Instant createdAt) {
}
