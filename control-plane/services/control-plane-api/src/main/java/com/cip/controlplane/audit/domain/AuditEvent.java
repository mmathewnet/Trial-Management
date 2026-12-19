package com.cip.controlplane.audit.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An audit event as stored (spec 009 FR-009-1, plan section 5). Immutable; events are only ever appended.
 * {@code before} and {@code after} are stored as JSON.
 */
public record AuditEvent(
        UUID id,
        Instant occurredAt,
        String actor,
        String actorRealm,
        String actorIp,
        UUID tenantId,
        String action,
        String target,
        Object before,
        Object after,
        String result,
        String requestId,
        String traceId) {

    public AuditEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(occurredAt, "occurredAt");
        requireLength(actor, 200, "actor");
        requireLength(actorRealm, 40, "actorRealm");
        requireLength(action, 60, "action");
        requireLength(target, 200, "target");
        requireLength(result, 20, "result");
    }

    private static void requireLength(String value, int max, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(name + " must be 1-" + max + " characters");
        }
    }
}
