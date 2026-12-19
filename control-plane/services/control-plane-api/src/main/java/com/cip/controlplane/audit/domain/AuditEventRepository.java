package com.cip.controlplane.audit.domain;

/** Append-only store of audit events. There is deliberately no update or delete (spec 009 FR-009-3). */
public interface AuditEventRepository {

    void append(AuditEvent event);
}
