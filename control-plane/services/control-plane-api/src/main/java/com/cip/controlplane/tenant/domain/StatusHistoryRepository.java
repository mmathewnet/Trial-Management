package com.cip.controlplane.tenant.domain;

import java.util.List;
import java.util.UUID;

/** Append-only status history in {@code control.tenant_status_history} (FR-001-7). */
public interface StatusHistoryRepository {

    void append(StatusChange change, String requestId);

    /** The tenant's status changes, newest first. */
    List<StatusChange> findByTenant(UUID tenantId);
}
