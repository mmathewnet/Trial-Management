package com.cip.controlplane.tenant.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One status change of a tenant: becomes a {@code tenant_status_history} row and an audit event
 * (FR-001-7).
 *
 * @param tenantId the tenant
 * @param from     previous status; {@code null} for the creation change
 * @param to       new status
 * @param reason   why; required for suspend and reactivate, otherwise optional
 * @param actor    who made the change (user or service id, never an email)
 * @param at       when
 */
public record StatusChange(UUID tenantId, TenantStatus from, TenantStatus to, String reason, String actor,
                           Instant at) {

    public StatusChange {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(at, "at");
    }
}
