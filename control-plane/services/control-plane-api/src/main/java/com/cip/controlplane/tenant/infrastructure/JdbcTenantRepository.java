package com.cip.controlplane.tenant.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.SlugTakenException;
import com.cip.controlplane.tenant.domain.Tenant;
import com.cip.controlplane.tenant.domain.TenantRepository;
import com.cip.controlplane.tenant.domain.TenantStatus;

/** {@code control.tenants} with bound parameters only (plan section 10). */
@Repository
class JdbcTenantRepository implements TenantRepository {

    private static final String INSERT = """
            INSERT INTO control.tenants
              (id, slug, display_name, plan_code, first_admin_email, status, schema_name, db_role, realm_name,
               subdomain, created_at, created_by, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SELECT = """
            SELECT id, slug, display_name, plan_code, first_admin_email, status, created_at, created_by, updated_at,
                   version
            FROM control.tenants
            """;

    private final JdbcClient jdbc;

    JdbcTenantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Tenant tenant) {
        Slug slug = tenant.slug();
        try {
            jdbc.sql(INSERT)
                    .params(tenant.id(), slug.value(), tenant.displayName(), tenant.planCode(), tenant.firstAdminEmail(),
                            tenant.status().name(), slug.schemaName(), slug.dbRole(), slug.realmName(), slug.subdomain(),
                            utc(tenant.createdAt()), tenant.createdBy(), utc(tenant.updatedAt()), tenant.version())
                    .update();
        } catch (DuplicateKeyException e) {
            throw new SlugTakenException(e);
        }
    }

    @Override
    public Optional<Tenant> findById(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = ?").param(id).query(JdbcTenantRepository::map).optional();
    }

    private static Tenant map(ResultSet rs, int rowNum) throws SQLException {
        return Tenant.restore(
                rs.getObject("id", UUID.class),
                Slug.of(rs.getString("slug")),
                rs.getString("display_name"),
                rs.getString("plan_code"),
                rs.getString("first_admin_email"),
                TenantStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("created_by"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getLong("version"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
