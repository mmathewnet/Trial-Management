package com.cip.controlplane.audit.application;

import java.util.UUID;

/**
 * What the caller records; the recorder adds who, when, from where and the request id.
 *
 * @param action   for example {@code tenant.suspend} (at most 60 characters)
 * @param target   the resource acted on, for example {@code tenant/<id>} (at most 200 characters)
 * @param tenantId the tenant concerned, or {@code null} for platform-wide actions
 * @param before   state before the change, serialised to JSON, or {@code null}
 * @param after    state after the change, serialised to JSON, or {@code null}
 * @param result   the outcome
 */
public record AuditEntry(String action, String target, UUID tenantId, Object before, Object after, AuditResult result) {
}
