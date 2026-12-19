package com.cip.controlplane.tenant.infrastructure;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.tenant.domain.StatusChange;
import com.cip.controlplane.tenant.domain.StatusHistoryRepository;
import com.cip.controlplane.tenant.domain.TenantStatus;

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

    @Override
    public List<StatusChange> findByTenant(UUID tenantId) {
        return jdbc.sql("""
                SELECT tenant_id, from_status, to_status, reason, actor, at
                FROM control.tenant_status_history WHERE tenant_id = ? ORDER BY at DESC, id DESC
                """)
                .param(tenantId)
                .query((rs, n) -> new StatusChange(
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("from_status") == null ? null : TenantStatus.valueOf(rs.getString("from_status")),
                        TenantStatus.valueOf(rs.getString("to_status")),
                        rs.getString("reason"),
                        rs.getString("actor"),
                        rs.getObject("at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
