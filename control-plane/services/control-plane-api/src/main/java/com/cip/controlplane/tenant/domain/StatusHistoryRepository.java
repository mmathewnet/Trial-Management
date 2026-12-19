package com.cip.controlplane.tenant.domain;

/** Append-only status history in {@code control.tenant_status_history} (FR-001-7). */
public interface StatusHistoryRepository {

    void append(StatusChange change, String requestId);
}
