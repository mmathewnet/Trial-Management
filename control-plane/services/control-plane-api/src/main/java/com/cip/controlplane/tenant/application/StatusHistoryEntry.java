package com.cip.controlplane.tenant.application;

import java.time.Instant;

/** One status change as the history endpoint shows it (FR-001-7). {@code fromStatus} is null for creation. */
public record StatusHistoryEntry(String fromStatus, String toStatus, String reason, String actor, Instant at) {
}
