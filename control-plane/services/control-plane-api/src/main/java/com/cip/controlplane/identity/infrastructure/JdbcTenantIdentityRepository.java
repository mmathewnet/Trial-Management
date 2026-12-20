package com.cip.controlplane.identity.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.identity.application.TenantIdentityRepository;

/** {@code control.tenant_identity} as {@code cp_app}. */
@Repository
class JdbcTenantIdentityRepository implements TenantIdentityRepository {

    private final JdbcClient jdbc;

    JdbcTenantIdentityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<TenantIdentity> find(UUID tenantId) {
        return jdbc.sql("SELECT tenant_id, realm_template_version, first_admin_user_id, invite_sent_at FROM control.tenant_identity WHERE tenant_id = ?")
                .param(tenantId)
                .query((rs, n) -> {
                    OffsetDateTime sent = rs.getObject("invite_sent_at", OffsetDateTime.class);
                    return new TenantIdentity(rs.getObject("tenant_id", UUID.class), rs.getInt("realm_template_version"),
                            rs.getObject("first_admin_user_id", UUID.class), sent == null ? null : sent.toInstant());
                })
                .optional();
    }

    @Override
    public void upsert(UUID tenantId, int templateVersion, UUID firstAdminUserId, Instant now) {
        jdbc.sql("""
                INSERT INTO control.tenant_identity (tenant_id, realm_template_version, first_admin_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id) DO UPDATE SET realm_template_version = excluded.realm_template_version,
                    first_admin_user_id = excluded.first_admin_user_id, updated_at = excluded.updated_at
                """)
                .params(tenantId, templateVersion, firstAdminUserId, utc(now), utc(now))
                .update();
    }

    @Override
    public void markInviteSent(UUID tenantId, Instant at) {
        jdbc.sql("UPDATE control.tenant_identity SET invite_sent_at = ?, updated_at = ? WHERE tenant_id = ?")
                .params(utc(at), utc(at), tenantId).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
