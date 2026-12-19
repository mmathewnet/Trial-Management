package com.cip.controlplane.tenant.infrastructure;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.tenant.domain.StatusChange;
import com.cip.controlplane.tenant.domain.StatusHistoryRepository;

/** {@code control.tenant_status_history}: insert only; {@code cp_app} cannot update or delete it (TS-001-41). */
@Repository
class JdbcStatusHistoryRepository implements StatusHistoryRepository {

    private final JdbcClient jdbc;

    JdbcStatusHistoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(StatusChange change, String requestId) {
        jdbc.sql("""
                INSERT INTO control.tenant_status_history (tenant_id, from_status, to_status, reason, actor, at, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """)
                .params(change.tenantId(), change.from() == null ? null : change.from().name(), change.to().name(),
                        change.reason(), change.actor(), OffsetDateTime.ofInstant(change.at(), ZoneOffset.UTC),
                        requestId)
                .update();
    }
}
